# QPlay → K5 凯酷（HUMAX CHN.SOP）适配

日期：2026-12-22。路线：开源 AGPL-3.0，fork 自用适配，不商用。
上游：https://github.com/deku772/QPlay （v0.9.3，versionCode 142，上游提交 e53e974）
适配仓库：https://github.com/littleCareless/QPlay ，分支 `k5-adaptation`。

## 0. 当前状态（2026-12-22）

- 目标车辆：中国市场悦达起亚 K5 凯酷 380T GT-Line 焕新版 2021 款（G4NN，HUMAX 车机）。
- 适配已完整实现并构建出 debug/release APK；宁已确认车机可安装第三方 APK，
  `aufn-carplay` 与 `kiaplay` 均已实车装机测试，因此不再要求探针先行。
- 已实现：HUMAX 仪表 TBT 输出、方向盘按键、360/SVM 倒挡让出与恢复、音频焦点与
  usage 路由、日夜联动、MFi AUTO 硬件自检测与 I2C JNI。
- 已剥离非 K5 车辆专用通道与资源，包括 BYD 仪表/HUD/SOME-IP、奇瑞 CAN 桥等；
  保留 AGPL 声明、上游归属、四协议引擎及手机生态必需标识。
- 2026-12-22 已合并上游 0.9.3（e53e974）：CarLife 投屏全屏/边距、Android 4.x
  老车机 profile 与 BLE 版本保护、libusbio DT_HASH 修复；合并无冲突，K5 适配与品牌剥离保留。
- 单元测试：`testGithubDebugUnitTest` 共 743 个，0 失败、0 错误、0 跳过。
- 构建限制：`lintVitalAnalyze` 因 Kotlin embeddable 与 lint 工具链不兼容而跳过；
  app lint 独立结果尚未核实，不能视为 lint 已通过。
- 2026-12-23 首次装车（Android 9、无旧 QPlay）提示“应用未安装”：CAMERA 权限隐含的
  `android.hardware.camera` 必需特性疑似拒装原因，已与 faketouch 一并改非必需并重打，待复装确认。
- 当前仍待宁按第 7 节装车清单完成实车验证；仪表、方控、360、音频与日夜参数以实车结果为准。

## 1. 工程结构（已核实，读源码）

- 根：`source/` 为 Gradle 工程（settings.gradle.kts，模块 `:app` + `:contract`），
  另有 `docs/`（构建交接、CarLife/HiCar 方案、低端车机适配）、`third_party/`、`decompiled-sdk/`、`tools/`。
- app：applicationId `com.qplay.app`，compileSdk/targetSdk 36，minSdk 16（debug 变体 minSdk 21），
  双 ABI jniLibs（arm64-v8a / armeabi-v7a，含 libusb/libusbio 等），产物名 `QPlay-<version>.apk`，
  另有 floating 变体。签名：`headunit-release-key.jks` + `key.properties` 在仓内（自用可沿用或换自有 key；
  换 key 后与原版 APK 不能覆盖升级，需先卸载）。
- 包结构（app/src/main/java）：
  - `com.andrerinas.openheadunit` — Headunit Revived 基座：aap(AA)、carlife、carplay(投影 Activity/Runtime)、
    cluster（仪表镜像）、hud（BYD 输出）、connection（方控/热点）、decoder、view、main/settings。
  - `com.shilapi.xcertplay` — CarPlay 栈：iap2、airplay、mfi、transport、network、orchestration、hud(BYD)。
  - `com.qplay` — app 本体、floating、update、hicar（stack/startup/wifi/wireless）。
  - `com.baidu.carlifevehicle` — 百度 CarLife 车机 SDK 代码；`com.ucar` 等。
- 权限（AndroidManifest，节选关键）：蓝牙全套、Wi-Fi 状态/变更/组播、定位（含后台）、录音、
  悬浮窗、MANAGE_USB、开机自启、前台服务、WRITE_SETTINGS/WRITE_SECURE_SETTINGS、
  QUERY_ALL_PACKAGES、REQUEST_INSTALL_PACKAGES、相机、电话状态等共 36 项。
  K5 上逐项授权，WRITE_SECURE_SETTINGS 普通 APK 一般拿不到，属可选降级项，需实测影响。

## 2. CarPlay 链路与 MFi（关键修正）

之前结论「QPlay 不碰原车 MFi」需修正：**代码里有完整的硬件 MFi 通道**，软件身份只是其一。

- 软件身份：`app/src/main/assets/offline-mfi/`（certificate.p7b + identity.pk8），
  `LocalMfiAuthenticationClient`（P-256，NONEwithECDSA，32 字节摘要直接签）。
  注释明说：签名有效只证明密钥自洽，不保证 iPhone 信任。
- 硬件通道：`MfiAuthenticator` 接口（protocolMajor/readCertificate/signChallenge）三实现：
  Local（软件）、Remote（远程服务/BAA）、`MfiAuthenticationClient`（真协处理器寄存器协议，
  寄存器 0x00 设备版本、0x02 协议主版本、0x30 证书长度、128 字节窗口读证书，LIVI I2C 序列）。
- 发现：`MfiDeviceScanner` 探 I2C 地址 **0x10、0x11**（选 0x00 寄存器+STOP+纯读），
  `MfiRuntime.scan()` 15 秒超时封装。
- I2C 传输两条：`Ch341I2cTransport`（USB CH341 桥外接 MFi 芯片）、
  `LinuxI2cTransport`（板载 `/dev/i2c-N` 节点；注释明说需目标构建授予 app 访问权，
  不绕 SELinux/设备权限）。
- iAP2：`com.shilapi.xcertplay.iap2`（body/catalog/message/session/trace/wire），
  transport 含蓝牙 RFCOMM、有线 USB mux/NCM、无线 control、Lockdown 配对。
- 无线：network 包 Wi-Fi P2P group、LocalOnlyHotspot、手动热点、车机热点复用多模式。
- AirPlay：`airplay/AirPlaySession.kt`、`MfiSapAuthSetup.kt`。

**对 K5 的意义**：若 HUMAX 把原车 MFi 协处理器挂在某条 I2C 总线上且 `/dev/i2c-N`
对第三方 APK 可 open，fork 只需选 LinuxI2cTransport + 扫描，即可用原车真身份，
绕开借身份的失效风险。若节点被 SELinux/权限锁死（大概率），退回软件身份，
或外接 CH341+MFi 芯片（多一个 USB 设备，不优雅）。这正是第 4 节探测要回答的。

## 3. 仪表 / 方控 / 共存适配点

- 仪表数据：iAP2 RouteGuidance（0x5201/0x5202）已解析（maneuver/距离/路名/剩余里程时间，
  见 xcertplay/hud/BydHudRouteState、BydManeuverCodes、iap2/catalog/Iap2Endpoint）。
- 仪表输出：全部 BYD 专用——openheadunit/hud/Byd*（SOME/IP HUD、高德广播 com.byd.*）、
  xcertplay/hud/BydClusterBridge。**K5 适配点①**：新增 HumaxClusterOutput，
  把同一份 RouteGuidance 数据喂给 HUMAX 仪表通道；但 HUMAX 通道协议（广播/CAN/私有服务）未知，
  需先探原厂百度导航触发仪表时发的广播/服务（logcat + 包名清单，见探测步骤）。
- 仪表镜像：openheadunit/cluster 有完整的次屏 Presentation 镜像（ClusterProjectionController 等，
  AA 单流采样镜像）。若 HUMAX 仪表是独立 Display 且允许第三方 Presentation，可直接镜像地图画面，
  比元数据通道更省事——探测时看 Display 列表。
- 方控：connection/CarKeyReceiver（广播 KeyEvent）、SteeringWheelKeyForwarder、
  CheryCanKeyBridge（奇瑞专用）。**适配点②**：实测 HUMAX 方控走标准 MediaSession/KeyEvent
  还是私有广播；标准则零改动，私有则加一个 Receiver 映射。
- 360/倒车共存：文档未提。**适配点③**：试装时挂倒挡验证投屏 Activity 是否被原厂倒车画面顶掉、
  退出倒挡能否恢复；若冲突，加倒挡广播监听自动让出/恢复（需先探倒挡信号广播）。
- 签名/安装：**适配点④**：原版 APK 签名 HUMAX 是否接受（白名单问题，issue #3 有百度车机装不上的先例）；
  自编译换自有 key 同理，第一步验证。
- 其他：分辨率/ DPI、音频焦点（原厂收音机/UVO 提示音共存）、开机自启、蓝牙列表只能一台 iPhone 的限制。

## 4. 历史记录：探原车 MFi 调用方案（已被完整实现取代）

> 本节保留适配前的调研思路。宁已确认车机可装 APK 且参考实现已实车测试，
> 当前版本直接采用 MFi AUTO 自检测，不再要求先装探针。

公开资料：无 HUMAX CHN.SOP 专用 MFi 暴露方式记载（已搜中英文）。通用事实：
MFi 协处理器（如 MFI337S3959）走 I2C、地址 0x10/0x11，xcertplay/QPlay 已实现寄存器协议；
成败取决于车机是否把 I2C 节点暴露给第三方 APK。

探测分三级，全部只读、不刷机、不改系统、停车操作：

**一级（零安装，5 分钟）**
1. 设置→系统/版本：拍 SW 版本全串（DL3C.CHN.SOP...）、Android 版本。
2. 工程模式（若有入口）：看硬件/外设列表有无 MFi/iAP2/CarPlay 字样，拍照。
3. 预期：确认平台与系统版本；风险：无。不要改工程模式任何开关。

**二级（装探测 APK，宁确认后）**
- 源码已备：`~/workspace/qplay-k5/probe/MfiProbeActivity.java`（未构建未分发）。
  只读列：Build 信息、/dev/i2c-* 节点及 canRead/canWrite/open 是否成功（open 后立即关，
  不发 I2C 事务）、含 carplay/mfi/iap2/humax/kia/carlife/uvo 的包名、公开系统服务存在性。
- 预期判读：有 i2c 节点且 open=OK → 硬件 MFi 路线大概率通，下一步用 QPlay 的
  MfiDeviceScanner 探 0x10/0x11（只读寄存器 0x00）；节点存在但 open=FAIL → SELinux/权限锁，
  退软件身份；无节点 → 同退。
- 风险：装第三方 APK 本身（宁已确认车机可装）；探测不写任何东西，可卸载。

**三级（logcat，需 ADB 或车机终端入口，视条件）**
- 原厂百度导航开导航时抓 logcat，看仪表映射的广播 action/服务名；
  挂倒挡看倒车信号广播；按方控看 KeyEvent/广播。只读抓日志，不改系统。
- 预期：拿到 HUMAX 仪表/倒挡/方控三条通道的真实接口，适配点①②③从猜测变清单。

## 5. 历史记录：原版试装清单（已被第 7 节装车清单取代）

顺序：签名→有线→无线→360→仪表→方控→回退。每步不过先停，不要跳步。

1. **安装**：装原版 APK。预期：正常安装、图标出现。排障：解析错误=ABI/Android 版本；
   安装被拒/签名校验=白名单，需自编译换签名或放弃此路；装完逐项给权限（蓝牙/Wi-Fi/定位/悬浮窗/录音/USB）。
2. **有线 CarPlay**：USB 线连 iPhone（蓝牙先配对，列表只留这一台）。
   预期：QPlay CarPlay Tab 出画面、触控、音频走车机喇叭、Siri 可唤醒。
   排障：无反应换 USB 口（数据口/充电口）；只充电=线材或 USB 角色问题；黑屏有声=解码/分辨率。
3. **无线 CarPlay**：拔线，蓝牙触发→Wi-Fi P2P/热点交接。
   预期：30 秒内自动上屏。排障：P2P 不通切热点复用模式；频繁断=5GHz/信道/车机 Wi-Fi 能力。
4. **360/倒车共存**：CarPlay 导航中挂倒挡。预期：倒车画面优先，退挡回 CarPlay。
   排障：画面被顶掉不恢复=适配点③需改代码；倒车不显示=立即停用并卸载（安全项）。
5. **仪表**：CarPlay 开导航看仪表。预期（大概率）：无映射（BYD 出口）。记录现象即可，
   这是适配点①的输入，不是失败。
6. **方控**：音量/切歌/接听。预期：音量多半通（系统级），切歌看 MediaSession。
   记录哪几颗通、哪几颗不通。
7. **原厂共存**：退出 QPlay，用原厂 CarLife/百度导航/UVO 各开一次。
   预期：全部正常。排障：蓝牙被占、音频焦点残留→重启车机恢复并记录。
8. **回退**：卸载 QPlay，确认原厂功能如初。不 root 不刷机，卸载即净。

## 6. 下一步

1. 按第 7 节装车清单停车验证，先 debug 看日志，再换 release 日常使用。
2. 记录 MFi AUTO 后端选择、仪表 TBT、方控键值、360 让出恢复、音频与日夜结果。
3. 若仪表无显示，优先核对 VHAL 写入日志与 `NAVI_STATUS_GUIDING` 常量 A/B；
   若方控 166/167 语义与实车不一致，以实车键值为准修正映射。

## 7. 完整实现与构建结果（2026-12-22，宁确认不用探针、aufn/kiaplay实车测过）

### 实现清单
- M3 仪表：HumaxClusterOutput 完整接线（VHAL VENDOR_CANTX_CLU_TBT_*、iAP2 RouteGuidance 翻译、MCAN 码表、距离编码、单线程 worker、默认开、vhal_prop_set 不存在时 dry-run 日志）。NAVI_STATUS_GUIDING=1（备选 6，实车 A/B 单常量）。
- M4 方控 GLOBAL_BUTTON（231 Siri/274/275 切歌/166/167 播放暂停/5/6 接听挂断，166/167 按 kiaplay 实测）、SVM/360 倒挡让出恢复（ACTION_CAM_STARTED/STOPED + Settings.Global 双通道，退挡 400ms 重绑 Surface 请求关键帧）、音频 usage 路由+焦点协调（media1/call2/ringtone6/navigation12/Siri16）、日夜联动（DISPLAY_MODE_TYPE + VHAL 夜传感器轮询）。
- MFi AUTO：默认硬件自检测（缓存→/dev/i2c-* 枚举探 0x10/0x11→CH341→软件身份兜底），总预算 4.5s；Settings.mfiMode=auto/hardware-only/local（暂无 UI，prefs 设置）。新增 libxcertplay_i2c.so JNI（arm64-v8a+armeabi-v7a）。
- 剥离：BYD 仪表/HUD/SOME-IP、奇瑞 CAN 桥、丰田/iCAR/Redmi 等非 K5 车型功能代码、品牌 Manifest queries/权限/组件、BYD 图标资源与诊断文案。保留：AGPL 声明、上游致谢（含 BYDMate）、四协议手机生态必需标识、百度 CarLife SDK 内部常量、vehicle_brands 车型选择数据、历史决策注释。APK dex 审计：Humax*/MfiDeviceScanner/SvmCameraWatcher 在包内，com/byd、BydHud、CheryCan、someip 类名零残留。

### 构建命令（通用，不含本机路径）
```bash
git submodule update --init --recursive
export JAVA_HOME=<JDK17 路径>
export ANDROID_HOME=<Android SDK 路径>   # 需 platforms android-36+34、build-tools 35.0.0、NDK 27、CMake 3.22.1
export PATH=$JAVA_HOME/bin:$PATH
cd source
./gradlew :app:testGithubDebugUnitTest :app:assembleGithubDebug :app:assembleGithubRelease
```
注：本机 lintVitalAnalyze（openhc:platform/contract/app）因 Kotlin embeddable 与 lint 工具链不兼容报 PrintingMessageCollector NoClassDefFound，构建时以 -x 跳过 lintVital 三任务；app lint 独立结果尚未核实。injectIccoaDex 需 java 在 PATH 中（追加 ICCOA SDK dex 并重签名）。

### 产物（2026-12-22 本机构建）
- Release：com.qplay.app 0.9.3 (142)，minSdk16/target36，arm64-v8a+armeabi-v7a，13,519,333 B，SHA-256 8d2cb935e13fb448c761f021588d8c2f2c1f51a1a78c5e85c9c83c814af4fc1c，签名证书 SHA-256 3464200ac28fa4ed3482c38143f1012da2aab4180ae952aedb7b9bfbfacb3f65（与 0.9.2 相同，可覆盖升级；injectIccoaDex 重签名后 apksigner verify 通过，META-INF 未保护警告为注入方式固有）。
- Debug 日志版：com.qplay.app.debug 0.9.3-debug (142)，22,440,208 B，SHA-256 02583a6c4ffb39f3774a9b75382813d22ae71b15e5302413005184bb86647259。
- 单测：testGithubDebugUnitTest 共 743 个，0 失败、0 错误、0 跳过。

### 装车清单（停车操作，不再要求探针）
1. 备份回退：记录原厂 SW 版本；确认可卸载第三方 APK；先装 debug 版看日志，稳定后换 release（包名不同可共存，勿同时开 CarPlay）。
2. 权限：蓝牙/Wi-Fi/定位/悬浮窗/录音/USB 逐项授予；WRITE_SECURE_SETTINGS 拿不到属预期降级。
3. MFi AUTO 日志：启动 CarPlay 看日志后端选择（I2C 节点/CH341/软件兜底）；怀疑硬件签名异常时 prefs 设 mfiMode=hardware-only 复现。
4. CarPlay 有线→无线：有线先通（画面/触控/音频/Siri），再拔线验无线自动上屏与重连。
5. 仪表 TBT：CarPlay 导航看仪表转向/距离/路名；无显示先查日志 VHAL 写入与 NAVI_STATUS（1 不行改常量 6 A/B）。
6. 方控：231 Siri、274/275 切歌、166/167 播放暂停（与 hm 文档 CHANNEL 语义冲突，以实车为准）、5/6 接听挂断；装后重启车机刷新 GLOBAL_BUTTON 接收者缓存。
7. 360 SVM：导航中挂倒挡，倒车画面优先；退挡 400ms 内回 CarPlay 画面（不恢复看 SvmCameraWatcher 日志）。
8. 音频：媒体/通话/铃声/导航提示/Siri 五路音量与 duck；原厂收音机/UVO 提示音共存。
9. 日夜：自动大灯/手动日夜切换，CarPlay 地图外观跟随。
10. 百度/UVO 共存：退出 QPlay 后原厂 CarLife/百度导航/UVO 各开一次；蓝牙列表只留本机 iPhone。
11. 日志抓取：debug 版 logcat 过滤 Humax/Mfi/Svm/CarPlay 关键字；异常时保留完整日志再卸载回退。
