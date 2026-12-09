# Indian Voice Navigator

A separate Android application in the existing Indian repository. It has its own application ID: indian.voice.navigator and builds into a separate APK.

## Current milestone

- Independent Android Gradle project in assistant-app/.
- Accessible starter screen.
- Destination names can be saved locally on the device and removed with a long press.
- The screen clearly states that saving a name does not yet save a geocoded route.
- No paid API key, AI API, Firebase SDK, or camera dependency is included.

## Planned navigation architecture

1. Resolve a typed destination into coordinates and let the user confirm the correct result.
2. Fetch a pedestrian route from OpenStreetMap-compatible data sources without a private API key, respecting the selected provider's usage policy.
3. Store the route geometry, road segments, crossing metadata, and turn instructions in a local database.
4. Use Android location updates to continuously match the user to the saved route.
5. Generate distance countdowns and turn prompts locally; avoid repeated network requests while on the saved route.
6. Re-route from the current location when the user deviates and network access is available.
7. Add offline map extracts and an offline routing engine for areas downloaded in advance.
8. Add an Android foreground location service, voice guidance, TalkBack testing, and careful battery management.

## Safety

This app is an assistive navigation aid, not a replacement for a white cane, guide dog, orientation and mobility skills, or checking traffic. Map data and GPS cannot confirm that a road crossing is safe. Crossing prompts must tell the user to stop and independently verify traffic before crossing.

## Build

The GitHub Actions workflow Build Indian Voice Navigator APK builds the debug APK from this folder.


## Current experimental walking guidance

The foreground navigation service tracks progress along the pedestrian route geometry and announces the next maneuver with approximate remaining route distance at about 100 m, 30 m, and near the turn. Arrival is announced only when both destination proximity and remaining route distance are small. GPS and OpenStreetMap data can be inaccurate; this build is experimental and is not safe to rely on for independent road travel. Test only in a controlled safe area with a companion and continue using established mobility aids and independent traffic checks.
