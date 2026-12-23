# DirectRouter architecture map

## Source layout

Production sources live under [app/src/main/java/com/directrouter/app/](../app/src/main/java/com/directrouter/app/). Tests use the parallel package layout under [app/src/test/java/com/directrouter/app/](../app/src/test/java/com/directrouter/app/).

| Area | Primary source paths | Responsibility | Existing test entry points |
| --- | --- | --- | --- |
| App entry / state | [DirectRouterApp.kt](../app/src/main/java/com/directrouter/app/DirectRouterApp.kt), [MainActivity.kt](../app/src/main/java/com/directrouter/app/MainActivity.kt), [MainViewModel.kt](../app/src/main/java/com/directrouter/app/MainViewModel.kt) | Application setup, screen wiring, settings and service actions | UI tests listed below |
| Host | [host/](../app/src/main/java/com/directrouter/app/host/): `HostRouterService`, `WifiDirectManager`, `NetworkInterfaceScanner`, `HostStateHolder` | Host lifecycle, Wi-Fi Direct and tethering interfaces | `HostScreenTest`, `RouterValidationTest` |
| Client | [client/](../app/src/main/java/com/directrouter/app/client/): `DirectVpnService`, `HevTunnelBridge`, `RouterEndpointDiscovery`, `ClientVpnStateHolder` | VPN lifecycle, native tunnel bridge, endpoint discovery | [RouterEndpointDiscoveryTest.kt](../app/src/test/java/com/directrouter/app/client/RouterEndpointDiscoveryTest.kt), `ClientVpnScreenTest` |
| Proxy | [proxy/](../app/src/main/java/com/directrouter/app/proxy/): `HybridProxyServer`, HTTP and SOCKS handlers, `OutboundConnector`, `ProxySecurityPolicy`, `ProxySocketTuning`, `TrafficStatsTracker` | Multiprotocol request handling, outbound sockets, policy, traffic accounting | [HybridProxyServerTest.kt](../app/src/test/java/com/directrouter/app/proxy/HybridProxyServerTest.kt), [ProxyHardeningTest.kt](../app/src/test/java/com/directrouter/app/proxy/ProxyHardeningTest.kt) |
| Settings / validation | [data/](../app/src/main/java/com/directrouter/app/data/): `RouterSettings`, `SettingsRepository`, `ValidationUtils` | Persistent settings, defaults, input validation | [SettingsRepositoryTest.kt](../app/src/test/java/com/directrouter/app/data/SettingsRepositoryTest.kt), `RouterValidationTest` |
| UI | [ui/](../app/src/main/java/com/directrouter/app/ui/): client, host, settings, components, theme, util | Compose screens, presentation utilities | [ClientVpnScreenTest.kt](../app/src/test/java/com/directrouter/app/ui/ClientVpnScreenTest.kt), [HostScreenTest.kt](../app/src/test/java/com/directrouter/app/ui/HostScreenTest.kt), [RouterValidationTest.kt](../app/src/test/java/com/directrouter/app/ui/RouterValidationTest.kt) |

## Runtime relationships

- `DirectRouterApp` supplies the settings repository; `MainActivity` connects screens to `MainViewModel`.
- The host service manages network attachment and starts the hybrid proxy. The proxy delegates protocol handling, outbound connection setup, policy and traffic accounting to its supporting classes.
- The client service uses endpoint discovery and the Java bridge to the native tunnel. The client state holder feeds the client UI.
- The settings repository persists preferences in DataStore and uses `ValidationUtils` for validation. The model and UI consume the resulting settings.

## Change-sensitive boundaries

| Contract | Source of truth |
| --- | --- |
| Package/application IDs, dependency versions, signing and build configuration | [app/build.gradle.kts](../app/build.gradle.kts), [build.gradle.kts](../build.gradle.kts), [settings.gradle.kts](../settings.gradle.kts) |
| Components, permissions and Android resources | [AndroidManifest.xml](../app/src/main/AndroidManifest.xml), [res/](../app/src/main/res/) |
| Persisted identifiers and model values | [SettingsRepository.kt](../app/src/main/java/com/directrouter/app/data/SettingsRepository.kt), [RouterSettings.kt](../app/src/main/java/com/directrouter/app/data/RouterSettings.kt) |
| Native bridge | [HevTunnelBridge.java](../app/src/main/java/com/directrouter/app/client/HevTunnelBridge.java) |
| Deployment metadata | [fastlane/metadata/android/](../fastlane/metadata/android/) |
| Build verification | [android-build.yml](../.github/workflows/android-build.yml), [Gradle wrapper](../gradle/wrapper/gradle-wrapper.properties) |

Do not rename these contracts or alter their values in a naming-only change. Confirm any additional use sites before renaming internal symbols. For network behavior and endpoint discovery context, read [tethering-fixed-ip.md](tethering-fixed-ip.md).
