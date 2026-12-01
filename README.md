# MotoTrace

简体中文 | [English](README.en.md)

## 项目是什么

MotoTrace 是一款面向摩旅的 Android 应用，将骑行路线、沿途照片和当时播放的歌曲信息关联到地图上。希望在很久以后，你仍能通过这些记录，想起那段路上的风景与音乐。

应用支持手动记录、头盔蓝牙或导航联动自动记录、历史行程回看和 GPX 导出。照片来自系统相册，歌曲信息来自可访问的媒体会话；这些功能需要相应权限。地图由 MapLibre 渲染。

## 界面展示

界面展示使用示例行程数据。

| 行程总览 | 行程详情 | 卫星地图 |
| --- | --- | --- |
| [![行程总览](docs/images/journey-overview.png)](docs/images/journey-overview.png) | [![行程详情与海拔曲线](docs/images/ride-detail.png)](docs/images/ride-detail.png) | [![卫星地图样式](docs/images/map-styles.png)](docs/images/map-styles.png) |

## 如何构建

准备 JDK 21 和 Android SDK Platform 35。可以使用 Android Studio 打开项目，在 SDK Manager 中安装所需 SDK，然后完成 Gradle 同步。

命令行构建时，将 `JAVA_HOME` 指向 JDK，并在项目根目录的 `local.properties` 中配置本机 SDK 路径：

```properties
sdk.dir=/absolute/path/to/Android/sdk
```

默认地图源无需申请 Key；如需更换服务，先按下方说明获取访问地址并配置，再在项目根目录运行：

```bash
./gradlew assembleDebug
```

Windows 使用 `gradlew.bat assembleDebug`。APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`，当前构建面向 Android 8.0 及以上的 `arm64-v8a` 设备或模拟器。

运行单元测试与静态检查：

```bash
./gradlew testDebugUnitTest lintDebug
```

构建体积优化与代码压缩后的 Release 包：

```bash
./gradlew assembleRelease
```

APK 输出到 `app/build/outputs/apk/release/app-release.apk`。未配置签名时默认回退为 `debug` 签名，便于外部贡献者本地构建验证；正式分发可在项目根目录新建被 Git 忽略的 `keystore.properties`（填写 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`），或通过 `RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 注入签名（加上 `-PREQUIRE_RELEASE_SIGNING=true` 可强制要求正式签名，避免版本升级断签导致行程记录无法覆盖保留）。推送 `v*` 版本标签时，[Release 工作流](.github/workflows/release.yml)会自动校验版本号、执行单测与 Lint，并使用仓库 Secrets（`RELEASE_KEYSTORE_BASE64` 及上述三个密码/别名项）构建签名 APK 与 SHA-256 校验文件发布至 GitHub Releases。

## 如何获取地图访问

### 默认服务 OpenFreeMap

项目默认使用 OpenFreeMap。其公共服务无需注册账号或申请 API Key，可以直接使用官方样式地址，见 [OpenFreeMap 官网](https://openfreemap.org/) 和 [接入指南](https://openfreemap.org/quick_start/)。

```text
https://tiles.openfreemap.org/styles/liberty
https://tiles.openfreemap.org/styles/dark
```

保留默认地图时，不需要额外申请服务。

### 其他服务

也可使用 MapTiler 等兼容 MapLibre 的服务，按其[官方文档](https://docs.maptiler.com/guides/developer/credentials/api-key/)申请 Key 和获取地图地址。现有高德预设使用瓦片直连，仅作个人学习与联调示例；公开分发或高频使用请按对应服务商条款替换为自有服务地址，且[高德 Android SDK 的 Key](https://developer.amap.com/api/maps-sdk-for-android/guide/create-project/get-key)需要单独接入 SDK，不能直接用于这些地址。

### 拿到访问地址后的配置

默认值集中在 [map.defaults.properties](map.defaults.properties)。无需修改 Kotlin 源码：在项目根目录新建 `map.local.properties`，只填写需要覆盖的字段，例如：

```properties
MAP_LIGHT_STYLE_URL=https://your-provider.example/light/style.json?key={key}
MAP_DARK_STYLE_URL=https://your-provider.example/dark/style.json?key={key}
MAP_POSITRON_STYLE_URL=https://your-provider.example/minimal/style.json?key={key}
MAP_API_KEY=your-key
MAP_VECTOR_GCJ02=false
```

把示例地址替换为服务商提供的真实地址。`{key}` 会在构建时替换为经过 URL 编码的 `MAP_API_KEY`；也可以直接填写完整访问地址。

| 配置项 | 用途 |
| --- | --- |
| `MAP_LIGHT_STYLE_URL` / `MAP_DARK_STYLE_URL` / `MAP_POSITRON_STYLE_URL` | 浅色、深色、极简地图的 MapLibre 样式 JSON 地址 |
| `MAP_VECTOR_GCJ02` | 三种矢量样式及自动模式的坐标系；WGS-84 为 `false`，GCJ-02 为 `true`，三个样式需一致 |
| `MAP_SATELLITE_TILE_URL` / `MAP_SATELLITE_LABEL_URL` | 卫星底图与路网标注的 XYZ 地址；标注地址可置空，二者需使用同一坐标系 |
| `MAP_SATELLITE_GCJ02` | 卫星图坐标系 |
| `MAP_ROAD_TILE_URL` / `MAP_ROAD_GCJ02` | 道路 XYZ 地址及坐标系 |
| `MAP_TILE_SUBDOMAINS` | 栅格地址中 `{s}` 的替换列表，逗号分隔，默认 `1,2,3,4`；无 `{s}` 时忽略 |
| `MAP_DEFAULT_PRESET` | 首次使用的预设，默认 `vector_auto`；其他可选 ID 见默认配置文件 |

栅格地址需保留 `{z}`、`{x}`、`{y}`。当前栅格渲染采用 `tileSize=256`、源最大缩放级别 18；其他规格可通过服务商的样式 JSON 接入。

同名配置的优先级：**Gradle `-P` 参数 > 环境变量 > `map.local.properties` > `map.defaults.properties`**。例如：

```bash
./gradlew assembleDebug -PMAP_DEFAULT_PRESET=vector_dark
```

保存配置后重新构建 APK。已有安装会保留用户选择的预设和自定义地址；更改构建默认预设不会覆盖它们，但内置预设会使用新编译的地图地址和坐标系。

`map.local.properties` 已被 Git 忽略，个人 Key 不应写入默认配置或提交到公开仓库。构建配置会进入 APK，不是密钥保密机制。

## 开源许可

本项目采用 [MIT 许可证](LICENSE)，允许商业使用、修改和分发，须保留版权声明及许可声明。软件按“现状”提供，不作任何担保。

Debug 演示路线使用 © OpenStreetMap contributors 的道路数据，遵循 [ODbL](https://opendatacommons.org/licenses/odbl/1-0/)；来源记录在[演示素材](app/src/debug/assets/demo-routes.json)中。行程时间、海拔、图片和歌曲信息均为模拟内容。
