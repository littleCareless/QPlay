// libxcertplay_i2c: Linux i2c-dev bridge for the onboard MFi authentication
// coprocessor (K5 adaptation; the upstream tree shipped LinuxI2cTransport.kt
// without any native implementation).
//
// Kotlin side: com.shilapi.xcertplay.transport.LinuxI2cNative
//   external fun open(devicePath: String): Int            // returns fd
//   external fun transaction(handle: Int, address7Bit: Int,
//                            writeData: ByteArray, readLength: Int): ByteArray
//   external fun close(handle: Int)
//
// Failures throw com.shilapi.xcertplay.transport.LinuxI2cNativeException
// (constructor (ILjava/lang/String;)V) carrying the raw errno; the Kotlin
// transport maps errno to I2cTransportException subtypes (13 -> permission,
// 121 EREMOTEIO -> NACK, 110 -> timeout, ...).
//
// Transaction model: ioctl(I2C_SLAVE) to select the 7-bit address, then
// write() and/or read(). The MFi register protocol above this layer always
// issues write-only register selects and read-only reads as separate
// transactions (STOP between), so no repeated-start combined transfer is
// needed; a combined write+read request is served as write-then-read.

#include <jni.h>

#include <cerrno>
#include <cstdint>
#include <cstring>
#include <string>

#include <fcntl.h>
#include <sys/ioctl.h>
#include <unistd.h>

// linux/i2c-dev.h constants, spelled out so the build does not depend on
// kernel headers being present in the NDK sysroot.
#ifndef I2C_SLAVE
#define I2C_SLAVE 0x0703
#endif
#ifndef I2C_TIMEOUT
#define I2C_TIMEOUT 0x0702
#endif

namespace {

// I2C_TIMEOUT is expressed in units of 10 ms. 200 ms caps a stuck bus so AUTO
// detection cannot blow its total budget on one node; the coprocessor answers
// register reads in well under that when present. Best effort: some adapters
// ignore the ioctl.
constexpr unsigned long kI2cTimeout10msUnits = 20;

void ThrowNativeException(JNIEnv* env, int errnoCode, const std::string& what) {
    const std::string message = what + ": " + std::strerror(errnoCode) +
                                " (errno=" + std::to_string(errnoCode) + ")";
    jclass exceptionClass =
        env->FindClass("com/shilapi/xcertplay/transport/LinuxI2cNativeException");
    if (exceptionClass == nullptr) {
        // FindClass left a pending NoClassDefFoundError; replace it with a
        // plain RuntimeException carrying the same message rather than
        // returning silently (callers must never see a fake success).
        env->ExceptionClear();
        jclass runtimeClass = env->FindClass("java/lang/RuntimeException");
        if (runtimeClass != nullptr) {
            env->ThrowNew(runtimeClass, message.c_str());
        }
        return;
    }
    jmethodID constructor =
        env->GetMethodID(exceptionClass, "<init>", "(ILjava/lang/String;)V");
    if (constructor == nullptr) {
        env->ExceptionClear();
        env->ThrowNew(exceptionClass, message.c_str());
        return;
    }
    jstring messageString = env->NewStringUTF(message.c_str());
    jobject exception =
        env->NewObject(exceptionClass, constructor, errnoCode, messageString);
    if (exception != nullptr) {
        env->Throw(static_cast<jthrowable>(exception));
    }
}

// Writes all bytes, retrying on EINTR. Returns false with errno set on failure
// (EIO when the device accepts fewer bytes than requested without an error).
bool WriteAll(int fd, const uint8_t* data, size_t length) {
    size_t offset = 0;
    while (offset < length) {
        const ssize_t written = ::write(fd, data + offset, length - offset);
        if (written < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (written == 0) {
            errno = EIO;
            return false;
        }
        offset += static_cast<size_t>(written);
    }
    return true;
}

// Reads exactly length bytes, retrying on EINTR. A short/EOF read is EIO:
// the MFi layer expects an exact-length register response or an error.
bool ReadAll(int fd, uint8_t* data, size_t length) {
    size_t offset = 0;
    while (offset < length) {
        const ssize_t read = ::read(fd, data + offset, length - offset);
        if (read < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (read == 0) {
            errno = EIO;
            return false;
        }
        offset += static_cast<size_t>(read);
    }
    return true;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_transport_LinuxI2cNative_open(JNIEnv* env, jobject /*thiz*/,
                                                         jstring devicePath) {
    if (devicePath == nullptr) {
        ThrowNativeException(env, EINVAL, "open: device path is null");
        return -1;
    }
    const char* pathChars = env->GetStringUTFChars(devicePath, nullptr);
    if (pathChars == nullptr) {
        return -1;  // OutOfMemoryError already pending.
    }
    const std::string path(pathChars);
    env->ReleaseStringUTFChars(devicePath, pathChars);

    // Defense in depth: the Kotlin side already enforces /dev/i2c-N, but never
    // open an arbitrary node from native code.
    if (path.rfind("/dev/i2c-", 0) != 0) {
        ThrowNativeException(env, EINVAL, "open: not an I2C device node: " + path);
        return -1;
    }

    const int fd = ::open(path.c_str(), O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        ThrowNativeException(env, errno, "open " + path);
        return -1;
    }
    // Best effort bus timeout; ignore adapters that reject it.
    ::ioctl(fd, I2C_TIMEOUT, kI2cTimeout10msUnits);
    return fd;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_shilapi_xcertplay_transport_LinuxI2cNative_transaction(
    JNIEnv* env, jobject /*thiz*/, jint handle, jint address7Bit,
    jbyteArray writeData, jint readLength) {
    if (handle < 0) {
        ThrowNativeException(env, EBADF, "transaction: invalid handle");
        return nullptr;
    }
    if (address7Bit < 0 || address7Bit > 0x7f) {
        ThrowNativeException(env, EINVAL, "transaction: address is not 7-bit");
        return nullptr;
    }
    if (readLength < 0) {
        ThrowNativeException(env, EINVAL, "transaction: negative read length");
        return nullptr;
    }

    // Select the slave for this transaction: the same fd serves both MFi
    // candidate addresses (0x10 / 0x11), so this cannot be done once at open.
    if (::ioctl(handle, I2C_SLAVE, static_cast<unsigned long>(address7Bit)) < 0) {
        ThrowNativeException(env, errno, "ioctl I2C_SLAVE");
        return nullptr;
    }

    const jsize writeLength = writeData == nullptr ? 0 : env->GetArrayLength(writeData);
    if (writeLength > 0) {
        jbyte* writeBytes = env->GetByteArrayElements(writeData, nullptr);
        if (writeBytes == nullptr) {
            return nullptr;  // OutOfMemoryError already pending.
        }
        const bool ok = WriteAll(handle, reinterpret_cast<const uint8_t*>(writeBytes),
                                 static_cast<size_t>(writeLength));
        const int savedErrno = errno;
        env->ReleaseByteArrayElements(writeData, writeBytes, JNI_ABORT);
        if (!ok) {
            ThrowNativeException(env, savedErrno, "write");
            return nullptr;
        }
    }

    jbyteArray result = env->NewByteArray(readLength);
    if (result == nullptr) {
        return nullptr;  // OutOfMemoryError already pending.
    }
    if (readLength > 0) {
        jbyte* readBytes = env->GetByteArrayElements(result, nullptr);
        if (readBytes == nullptr) {
            return nullptr;
        }
        const bool ok = ReadAll(handle, reinterpret_cast<uint8_t*>(readBytes),
                                static_cast<size_t>(readLength));
        const int savedErrno = errno;
        // Commit whatever was read even on failure; the exception discards it.
        env->ReleaseByteArrayElements(result, readBytes, 0);
        if (!ok) {
            ThrowNativeException(env, savedErrno, "read");
            return nullptr;
        }
    }
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_shilapi_xcertplay_transport_LinuxI2cNative_close(JNIEnv* env, jobject /*thiz*/,
                                                          jint handle) {
    if (handle < 0) {
        ThrowNativeException(env, EBADF, "close: invalid handle");
        return;
    }
    if (::close(handle) < 0) {
        ThrowNativeException(env, errno, "close");
    }
}
