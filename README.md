# MotoTrace 🏍️

**Zero-Battery Passive Motorcycle Track & Photo Map Recorder for Android (Zero-GMS / Open Source / BYOK)**

MotoTrace 是一个专为摩旅骑士设计的开源 Android 客户端（MVP）。它利用 Android 原生独有的 **`LocationManager.PASSIVE_PROVIDER`（被动定位监听）** 搭高德/百度地图导航的定位便车，在不额外唤醒 GPS 硬件（近乎 **0% 额外耗电**）的前提下，全自动完成**摩旅轨迹创建、暂停、恢复、结束**，并将旅途中随手拍摄的系统相册照片精准 **Pin 到轨迹地图对应位置** 上。

---

## ✨ 核心特性 (MVP)

### 1. 零额外耗电、零 GMS 依赖的 `PASSIVE` 定位引擎
- 直接调用 Android 系统底层 `android.location.LocationManager.PASSIVE_PROVIDER`（+ `minUpdateDistanceMeters = 5f`），完全不依赖 Google Play Services（GMS），国行定制系统与无谷歌框架的备用导航手机均可原生运行。
- 当你在骑行中打开高德地图、百度地图或车载投屏导航时，导航 App 请求的 `1 Hz` 高精度 GNSS 定位点会被系统内核直接零成本广播给 MotoTrace。
- 过滤精度 `> 35m` 的基站噪点与 `> 85 m/s`（隧道出入口）的瞬移飞点，底层 Room 数据库**始终存储纯净硬件 `WGS-84` 坐标**。

### 2. 全自动骑行生命周期状态机 (`RideStateMachine`)
- **自动创建 & 起点回填**：速度 `>= 20 km/h`（`5.5 m/s`）时进入候选缓冲；净位移突破 **`500m`** 后正式建档并**自动回填前 `500m` 起点轨迹**（日常下楼散步、挪车不误触，同时不丢出发路口）。
- **自动暂停 & 恢复**：加油、吃饭、服务区休息静止 `>= 3 分钟` 自动切入 `PAUSED`；重新起步（`>= 14.4 km/h` 或位移 `>= 60m`）自动无缝恢复记录。
- **自动收尾**：到达酒店/营地静止满 **`40 分钟`** 自动结束归档，并触发全量相册扫描与地图聚焦。
- **断流续接 & 一键合并**：前台服务采用 `START_STICKY` 自愈重启；若被极端省电策略误杀，`< 2 小时` 内重启自动续接未完结骑行，历史列表亦支持将相邻分段轨迹一键合并。

### 3. 随手拍相册自动 Pin 图 (`MediaStore` + 时间戳插值兜底)
- 骑行中无需打开 MotoTrace 拍照——直接用系统原生相机、专业模式或运动相机导图即可。
- 结合 `MediaStore.setRequireOriginal(uri)`（Android 10+ 合法读取未脱敏相机原图）与 `ExifInterface` 提取照片精确拍摄时间、经纬度及海拔。
- **冷启动丢星兜底**：若抓拍瞬间相机尚未完成 GPS 锁星（无 EXIF 坐标），`PhotoGeoMatcher` 会根据拍摄时间戳在已记录的轨迹点序列上进行**二分查找 + 线性插值**，依然能把照片精准钉在当时的弯道或垭口上。

### 4. 零 API 成本 + BYOK（自带免费瓦片源）地图引擎
- 基于纯 Java/Kotlin 开源离线地图引擎 `osmdroid`，无商业地图 SDK 封号或账单风险，内置本地瓦片缓存。
- 开箱内置 **OpenStreetMap Standard** 与 **CyclOSM（等高线地形骑行图）**。
- 支持自定义任意 `{z}/{x}/{y}` 免费瓦片模板（BYOK），并配备实时 **`GCJ-02`（火星坐标）动态偏移开关**：
  - **天地图个人开发者免费 Key**（`WGS-84`，关闭 GCJ-02 开关）
  - **MapTiler / Thunderforest 免费额度**（`WGS-84`，关闭 GCJ-02 开关）
  - **国内高德 / 腾讯瓦片格式**（开启 GCJ-02 开关即可严丝合缝对齐轨迹与照片，不污染底层 `WGS-84` 原始数据）

### 5. Android 8.0–15+ 全版本与国产定制 ROM 保活适配
- 覆盖 `minSdk = 26`（Android 8.0）至 `targetSdk = 35`（Android 15+），适配 Android 14/15 `FOREGROUND_SERVICE_LOCATION` 规范与 Android 13+ `READ_MEDIA_IMAGES` / Android 14+ 部分照片授权降级提示。
- 内置 **三星 One UI、小米 HyperOS/MIUI、vivo OriginOS、OPPO ColorOS、荣耀 MagicOS / 华为 HarmonyOS** 电池无限制白名单与自启动设置一键跳转引导。

### 6. 100% 数据主权与多格式导出
- **GPX 1.1 标准轨迹导出**：兼容佳明（Garmin）、两步路、行者、Google Earth 等全部户外软件。
- **Hugo 博客 JSON 导出**：一键生成与个人独立摩旅地图页面直通的结构化轨迹 + 照片元数据 JSON。

---

## 📂 项目架构

```text
MotoTrace/
├── app/src/main/java/com/mototrace/app/
│   ├── MotoTraceApp.kt                 # Application & Osmdroid 离线缓存初始化
│   ├── MainActivity.kt                 # 主界面：轨迹地图、底部抽屉、合并/导出与权限流
│   ├── compat/
│   │   ├── PermissionCompatHelper.kt   # Android 8.0 - 15+ 分级运行时权限兼容
│   │   └── RomKeepAliveHelper.kt       # 各大国产定制 ROM / One UI 省电白名单跳转器
│   ├── data/
│   │   ├── MapConfigStore.kt           # 预设底图 / BYOK 瓦片 URL / GCJ-02 开关配置
│   │   ├── MediaStorePhotoScanner.kt   # MediaStore + setRequireOriginal + EXIF 扫描器
│   │   ├── RideExporter.kt             # GPX 1.1 & Hugo Blog JSON 导出器
│   │   └── db/                         # Room 数据库 (rides, track_points, ride_photos)
│   ├── domain/
│   │   ├── RideStateMachine.kt         # 纯函数式自动建档/暂停/恢复/结束状态机
│   │   └── PhotoGeoMatcher.kt          # EXIF 坐标绑定 + 轨迹时间戳线性插值算法
│   ├── service/
│   │   └── PassiveTrackingService.kt   # 零 GMS PASSIVE 前台服务 & MediaStore 观察者
│   ├── ui/
│   │   ├── MotoMapView.kt              # 轨迹线、起终点与圆角照片聚合气泡渲染
│   │   ├── PhotoLightboxDialog.kt      # 全屏左右滑动照片预览 Lightbox
│   │   ├── SettingsSheet.kt            # BYOK 地图源配置与 ROM 保活向导面板
│   │   └── MainViewModel.kt            # 响应式 UI 状态流管理
│   └── util/
│       └── CoordTransform.kt           # Haversine 球面距离与 WGS-84 -> GCJ-02 转换
└── app/src/test/java/com/mototrace/app/
    └── MotoTraceDomainTest.kt          # 状态机、照片插值与坐标纠偏单元测试
```

---

## 🚀 本地构建与运行

### 环境要求
- **Android Studio Ladybug (2024.2+)** 或更高版本（内置 JDK 17 / JDK 21）
- **Android SDK Platform 35**

### 命令行编译 Debug APK 与运行单元测试

```bash
cd ~/MotoTrace

# 运行核心状态机与照片插值单元测试 + 构建 Debug 安装包
./gradlew testDebugUnitTest assembleDebug
```

构建产物位于：
`app/build/outputs/apk/debug/app-debug.apk`

如已连接开启 USB 调试的安卓手机，可直接安装：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## 🛡️ 骑行前推荐设置（一次性）

1. **开启被动守护开关**：进入 MotoTrace 点击右上角/状态栏开启「被动守护」。
2. **定位与相册权限**：授予精确位置（建议「始终允许」）、通知权限、相册读取权限及「读取照片位置信息（`ACCESS_MEDIA_LOCATION`）」。
3. **电池无限制（防杀后台）**：在设置面板点击「一键申请忽略电池优化」，并按机型提示将 MotoTrace 设为后台「无限制」（One UI / HyperOS / OriginOS / ColorOS 等）。
4. **正常使用高德/百度导航出发**：骑行超过 `500m` 自动建档，途中直接用系统相机随手拍照，停车休息满 `40 分钟` 自动归档成册！

---

## 📄 开源协议

本项目基于 [MIT License](LICENSE) 开源。欢迎摩友提交 Issue 与 Pull Request！
