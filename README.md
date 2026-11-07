# MotoTrace

**Zero-Battery Passive Motorcycle Track & Photo Map Recorder for Android (Zero-GMS / Open Source / BYOK)**

MotoTrace 是一个专为摩旅骑士设计的开源 Android 客户端。它利用 Android 原生底层 **`LocationManager.PASSIVE_PROVIDER`（被动定位监听）** 搭导航软件的定位便车，在不额外唤醒 GPS 硬件（待机近乎 **0% 额外耗电**）的前提下，结合**可配置的头盔蓝牙辅助识别、无通知栏依赖的地图保活感知与 6 轴姿态频谱算法**，全自动完成**摩旅轨迹创建、暂停、恢复、归档**，并将旅途中随手拍摄的系统相册原图精准 **Pin 到轨迹地图对应弯道/垭口** 上。

---

## 核心特性 (`v0.3.0`)

### 1. 四维可配置融合识别引擎（告别单车、汽车、高铁误触与低速漏录）
手表或纯 GPS 测速算法极易把拥堵路段的低速摩托误判为自行车，或把汽车/高铁误判为摩托。MotoTrace 采用四层物理与上下文信号融合（辅助项均可在偏好设置中自由开关）：
- **头盔蓝牙辅助识别（可配置 · 零品牌名硬编码）**：用户从系统已配对蓝牙列表中勾选自己的头盔耳机（以硬件 `MAC` 地址为唯一标识，重命名蓝牙别名亦不失效；完全基于蓝牙技术联盟 **Bluetooth SIG `BluetoothClass` 设备大类/子类 + `SDP` 服务协议 `UUID`（`HSP/HFP/A2DP/LE Audio`）+ 系统音频路由类型**判定设备属性，不硬编码任何品牌字符串；若勾选了车载音响/手表/音箱/外设等非耳机协议设备，自动弹出**「这台设备可能不是您的蓝牙耳机，是否确认？」**二次确认）。基于 `AudioManager.registerAudioDeviceCallback` 事件驱动（**0% 待机耗电**）：连上选定头盔耳机后，即便在市区 `17–25 km/h` 蠕行，位移满 **`200m`** 即可精准建档；停车摘盔关机后 **`8 分钟`** 自动提前归档！
- **免通知栏地图保活感知（可配置 · 动态包名发现）**：即便用户彻底关闭了导航软件的通知栏权限并在后台运行，MotoTrace 仍能通过标准系统特征感知导航状态（不硬编码任何第三方地图包名）：
  1. `AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` 导航专属播报音频流监听（零权限、事件驱动）；
  2. `PASSIVE_PROVIDER` 硬件 `~1 Hz` 卫星定位保活脉冲节律检测（零权限）；
  3. 可选 `UsageEvents.Event.FOREGROUND_SERVICE_START` 内核前台服务检测（通过系统 `PackageManager` 标准 `geo:` 协议与 `CATEGORY_MAPS` 动态发现本机已安装的任意地图软件）。
- **6 轴 IMU 压弯倾角 + SHL 踏频滤波**：仅在疑似骑行窗口按需唤醒陀螺仪与加速度计，解算**两轮压弯倾角耦合度**（区分四轮汽车平转弯）、**`> 6.4 Hz` 车架高频路感**（区分高铁平滑轨道与手持刷手机乘客），以及参考开源交通模式识别数据集（SHL Dataset）的 **`0.5–2.5 Hz` 单车踩踏节律滤波**。
- **轨道交通极速熔断与回溯清理**：对 `> 140 km/h` 高铁巡航直接拦截；即使列车从站台低速出站短暂触发缓冲或记录，加速突破阈值后也会立即**回溯销毁误触记录**，绝不污染摩旅路书。

### 2. 全屏黑曜石机能风（Obsidian Telemetry）空间地图交互
- **100% 全屏沉浸画布**：内置 GPU 硬件加速暗夜机能路网着色器、明亮街景、高清卫星影像（国内免 Key 直连秒开）与 `BYOK` 自定义瓦片源（支持实时 `GCJ-02` 纠偏渲染，底层数据库始终保存纯净硬件 `WGS-84` 坐标）。
- **极简悬浮 HUD 与两段式抽屉**：磨砂玻璃胶囊实时指示监测/蓝牙状态，等宽对齐数字（`tnum`）呈现里程、最高海拔与沿途实拍，历史路书卡片内嵌实拍缩略图画廊。

### 3. 随手拍相册自动 Pin 图 (`MediaStore` + 时间戳插值兜底)
- 骑行中无需打开 MotoTrace 拍照——直接用系统原生相机抓拍即可。
- 结合 `MediaStore.setRequireOriginal(uri)`（Android 10+ 合法读取未脱敏原图）与 `ExifInterface` 提取照片精确拍摄时间、经纬度及海拔。
- **冷启动丢星兜底**：若抓拍瞬间相机尚未完成 GPS 锁星（无 EXIF 坐标），`PhotoGeoMatcher` 会根据拍摄时间戳在轨迹点序列上进行**二分查找 + 线性插值**，依然能把照片精准钉在当时的弯道或山顶上。

### 4. Android 8.0–15+ 全版本保活与 100% 数据主权
- 覆盖 `minSdk = 26`（Android 8.0）至 `targetSdk = 35`（Android 15+），内置**三星 One UI、小米 HyperOS、vivo OriginOS、OPPO ColorOS、荣耀 MagicOS / 华为 HarmonyOS** 电池无限制白名单向导。
- 支持一键导出 **GPX 1.1 标准轨迹**（兼容佳明、两步路、行者、Google Earth）与 **Hugo 独立博客地图 JSON**。

---

## Roadmap（后期规划）

- [ ] **摩旅 BGM 时空胶囊（Ride Soundtrack）**：
  骑行途中无需录制任何原始音频（零体积膨胀、零版权负担），通过系统媒体会话元数据（`MediaSession` / 蓝牙 `AVRCP` 曲目信息）静默记录当时耳机里正在播放的 **`歌名 + 歌手 + 播放时间戳 + 途经经纬度与海拔`**。未来回顾某段国道或垭口轨迹、点开沿途照片时，卡片同步浮现*「途经折多山垭口 (4298m) · 正在听：xxx」*，支持按路线一键生成专属摩旅歌单并随 Hugo 博客 JSON 一起导出。
- [ ] **压弯倾角与海拔速度热力轨迹染色**：支持在地图上按实时海拔梯度或弯道速度切换轨迹渐变色带。
- [ ] **运动相机（Insta360 / DJI Action）导图时间轴对齐**：针对相机快慢几分钟的系统时钟偏差提供一键时间轴微调重匹配。

---

## 项目架构

```text
MotoTrace/
├── app/src/main/java/com/mototrace/app/
│   ├── MotoTraceApp.kt                     # Application、蓝牙与导航保活监听器初始化
│   ├── MainActivity.kt                     # 全屏空间地图 HUD 与两段式路书抽屉
│   ├── compat/
│   │   ├── BluetoothHeadsetHelper.kt       # 可配置头盔蓝牙选择、非耳机设备提醒与 0% 耗电连接监听
│   │   ├── NavigationKeepAliveDetector.kt  # 免通知栏地图语音流 / 1Hz GNSS / 内核前台服务感知
│   │   ├── PermissionCompatHelper.kt       # Android 8.0 - 15+ 分级运行时权限兼容
│   │   └── RomKeepAliveHelper.kt           # One UI / 国产定制 ROM 省电白名单向导
│   ├── data/
│   │   ├── MapConfigStore.kt               # 底图预设、BYOK 瓦片、蓝牙与导航感知开关存储
│   │   ├── MediaStorePhotoScanner.kt       # MediaStore + setRequireOriginal + EXIF 原图扫描器
│   │   ├── RideExporter.kt                 # GPX 1.1 & Hugo Blog JSON 导出器
│   │   └── db/                             # Room 数据库 (rides, track_points, ride_photos)
│   ├── domain/
│   │   ├── MotoSensorAnalyzer.kt           # 6 轴 IMU 压弯倾角、车架震动频谱与 SHL 单车踏频滤波
│   │   ├── RideStateMachine.kt             # 多源置信度融合自动建档/暂停/恢复/回溯纠错状态机
│   │   └── PhotoGeoMatcher.kt              # EXIF 坐标绑定 + 轨迹时间戳二分线性插值算法
│   ├── service/
│   │   └── PassiveTrackingService.kt       # 零 GMS PASSIVE 前台服务与动态传感器占空比调度
│   ├── ui/
│   │   ├── MotoMapView.kt                  # GPU 暗夜着色瓦片、琥珀轨迹光晕与实拍聚合画框
│   │   ├── PhotoLightboxDialog.kt          # 全屏照片预览与一键地图定位 Lightbox
│   │   ├── SettingsSheet.kt                # 底图切换、头盔蓝牙勾选、导航保活与后台保活面板
│   │   └── MainViewModel.kt                # 响应式 UI 状态流管理
│   └── util/
│       └── CoordTransform.kt               # Haversine 球面距离与 WGS-84 -> GCJ-02 转换
└── app/src/test/java/com/mototrace/app/
    └── MotoTraceDomainTest.kt              # 多模态状态机、蓝牙辅助、踏频滤波与照片插值单元测试
```

---

## 本地构建与运行

### 环境要求
- **Android Studio Ladybug (2024.2+)** 或更高版本（内置 JDK 17 / JDK 21）
- **Android SDK Platform 35**

### 命令行编译 Debug APK 与运行单元测试

```bash
cd ~/MotoTrace

# 运行全部领域单元测试 + 构建 Debug 安装包
./gradlew testDebugUnitTest assembleDebug
```

构建产物位于：
`app/build/outputs/apk/debug/app-debug.apk`

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。欢迎摩友提交 Issue 与 Pull Request！
