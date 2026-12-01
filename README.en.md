# MotoTrace

[简体中文](README.md) | English

## About

MotoTrace is an Android app for motorcycle trips. It connects your route, photos taken along the way, and information about the songs playing at the time on a map—so that, long after a ride, those records can bring back its scenery and music.

The app supports manual recording, automatic recording linked to helmet Bluetooth or navigation, browsing past trips, and GPX export. Photos come from the system gallery, and song information comes from accessible media sessions; these features require the relevant permissions. Maps are rendered with MapLibre.

## App preview

App previews with sample trip data.

| Journey overview | Ride details | Satellite map |
| --- | --- | --- |
| [![Journey overview](docs/images/journey-overview.png)](docs/images/journey-overview.png) | [![Ride details and elevation profile](docs/images/ride-detail.png)](docs/images/ride-detail.png) | [![Satellite map style](docs/images/map-styles.png)](docs/images/map-styles.png) |

## Build

Install JDK 21 and Android SDK Platform 35. You can open the project in Android Studio, install the required SDK through SDK Manager, and complete Gradle sync.

For command-line builds, point `JAVA_HOME` to your JDK and set your local SDK path in `local.properties` at the project root:

```properties
sdk.dir=/absolute/path/to/Android/sdk
```

The default map source requires no API key. If you choose another service, obtain its access URL and configure it as described below, then run from the project root:

```bash
./gradlew assembleDebug
```

On Windows, use `gradlew.bat assembleDebug`. The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. The current build targets `arm64-v8a` devices or emulators running Android 8.0 or later.

Run unit tests and static analysis:

```bash
./gradlew testDebugUnitTest lintDebug
```

Build a minified, resource-shrunk release APK:

```bash
./gradlew assembleRelease
```

The release APK is generated at `app/build/outputs/apk/release/app-release.apk`. When no release keystore is configured, the build falls back to the `debug` signing config so contributors can verify release builds locally. For official distribution, create a Git-ignored `keystore.properties` file at the project root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) or pass `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` via Gradle properties or environment variables (add `-PREQUIRE_RELEASE_SIGNING=true` to enforce release signing so in-place app upgrades preserve local trip data). Pushing a `v*` version tag triggers the [Release workflow](.github/workflows/release.yml), which verifies `versionName`, runs unit tests and Lint, signs the APK using repository secrets (`RELEASE_KEYSTORE_BASE64` plus the three credential secrets), and publishes the APK and SHA-256 checksum to GitHub Releases.

## Getting map access

### Default service OpenFreeMap

The project uses OpenFreeMap by default. Its public service requires no account or API key. Use the official style URLs directly; see the [OpenFreeMap website](https://openfreemap.org/) and [quick start guide](https://openfreemap.org/quick_start/).

```text
https://tiles.openfreemap.org/styles/liberty
https://tiles.openfreemap.org/styles/dark
```

No additional service registration is needed if you keep the default map.

### Other services

You can also use a MapLibre-compatible provider such as MapTiler; follow its [official documentation](https://docs.maptiler.com/guides/developer/credentials/api-key/) to obtain a key and map URLs. Existing AMap presets use direct tile URLs for personal evaluation and testing only; for public redistribution or heavy usage, configure compliant provider URLs under the provider's terms of service. Note that an [AMap Android SDK key](https://developer.amap.com/api/maps-sdk-for-android/guide/create-project/get-key) requires a separate SDK integration and cannot be used directly with those URLs.

### Configure the obtained URLs

Defaults are collected in [map.defaults.properties](map.defaults.properties). No Kotlin edits are needed: create `map.local.properties` at the project root and specify only the fields you want to override, for example:

```properties
MAP_LIGHT_STYLE_URL=https://your-provider.example/light/style.json?key={key}
MAP_DARK_STYLE_URL=https://your-provider.example/dark/style.json?key={key}
MAP_POSITRON_STYLE_URL=https://your-provider.example/minimal/style.json?key={key}
MAP_API_KEY=your-key
MAP_VECTOR_GCJ02=false
```

Replace these example URLs with actual URLs from your provider. At build time, `{key}` is replaced with the URL-encoded `MAP_API_KEY`. You may also supply complete access URLs directly.

| Setting | Purpose |
| --- | --- |
| `MAP_LIGHT_STYLE_URL` / `MAP_DARK_STYLE_URL` / `MAP_POSITRON_STYLE_URL` | MapLibre style JSON URLs for light, dark, and minimal maps |
| `MAP_VECTOR_GCJ02` | Coordinate system shared by all three vector styles and automatic mode: `false` for WGS-84, `true` for GCJ-02; all three styles must match |
| `MAP_SATELLITE_TILE_URL` / `MAP_SATELLITE_LABEL_URL` | XYZ URLs for satellite imagery and road labels; leave labels empty to disable the overlay; both must share a coordinate system |
| `MAP_SATELLITE_GCJ02` | Satellite coordinate system |
| `MAP_ROAD_TILE_URL` / `MAP_ROAD_GCJ02` | Road XYZ URL and coordinate system |
| `MAP_TILE_SUBDOMAINS` | Comma-separated replacements for `{s}` in raster URLs, default `1,2,3,4`; ignored when `{s}` is absent |
| `MAP_DEFAULT_PRESET` | Initial preset, default `vector_auto`; see the defaults file for other supported IDs |

Raster URLs must retain `{z}`, `{x}`, and `{y}`. The current raster renderer uses `tileSize=256` and source max zoom 18; use a provider's style JSON for other specifications.

Precedence for each setting: **Gradle `-P` argument > environment variable > `map.local.properties` > `map.defaults.properties`**. For example:

```bash
./gradlew assembleDebug -PMAP_DEFAULT_PRESET=vector_dark
```

Rebuild the APK after changing configuration. Existing installations retain the user's selected preset and custom URL; changing the build default does not override them. Built-in presets use the newly compiled URLs and coordinate settings.

Git ignores `map.local.properties`. Do not put personal keys in the defaults file or commit them to the public repository. Build configuration is embedded in the APK and does not keep keys secret.

## License

This project is licensed under the [MIT License](LICENSE). Commercial use, modification, and distribution are permitted, provided the copyright and permission notices are retained. The software is provided “as is”, without warranty.

Debug demo routes use road data © OpenStreetMap contributors under the [ODbL](https://opendatacommons.org/licenses/odbl/1-0/); provenance is recorded in the [demo asset](app/src/debug/assets/demo-routes.json). Ride times, elevation, images, and song information are simulated.
