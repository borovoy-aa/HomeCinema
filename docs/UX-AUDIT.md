# NODE01 UX/UI audit — alpha10 candidate

Baseline: combined staging `0244b2b5e282392913d004954994a25b2d9b5be7`. This audit makes the existing tools legible and discoverable; it adds no media source, remote backend or permissions.

| Before | After |
|---|---|
| Monitor hidden in Settings, one long card mixes values, graphs, process lists and toggles | Permanent ≥48 dp Monitor action in header and a visible Cinema shortcut, overview with CPU/RAM/temp/network and graph/module/OLED actions; separate graph and module pages |
| Wi-Fi link speed and disk under Diagnostics | Monitor shows device resources and separately labels the Wi-Fi link estimate; actual network check reachable directly; network configuration is in Settings → Сеть и доступ |
| Resource values could remain labelled current during stale state | Unknown values shown as —; a coalesced trailing check resolves a race entering the monitor, no new periodic timer |
| Remote lived in a scrollable list with variable-height feedback | Bounded one-screen controller; stable key geometry, status-only notifier, large directional/volume/playback buttons and explicitly labelled extra TV actions |
| Panel all-in-one vertical list | Monitor, cinema, TV, files, casting, settings group navigation; selected role still enforced by native backend; read-only viewers receive an explanation, not an inert button |
| Repeated decorative gradients and generic system typography | Flat midnight surfaces, consistent spacing, one local Onest type family, quantifiable figures, clear accent hierarchy |

## Semantic rules
CPU is the share of all cores for NODE01 visible processes, not total phone CPU. Phone RAM free and RSS are different measurements. Battery temperature is never described as CPU temperature. Network throughput is for the phone; Wi-Fi link speed is an association estimate, not actual transfer speed. Web shows only measurements provided by the existing panel sample; its LAN probe is not internet speed or TV speed. Missing data is not zero. Stale values are hidden from current-readout fields; historical charts use actual points and break across gaps.

The OLED screen stays black, uses two dim sparklines from existing bounded CPU/network history on sufficiently tall screens, no continuous graph timer or extra sampling, and changes only when the existing sample arrives. Missing history is labelled and gaps are not connected. Holding the screen awake is opt-in; it is not Android system AOD, does not bypass lockscreen and does not guarantee immunity from OLED burn-in.

The Android remote does not replay an uncertain command, and keeps the existing bounded ordered session queue. Stable remote controls are not rebuilt for each queue update. Extra actions explicitly say they open on TV. Web does not implement TV key control; it directs users to the Android TV remote. Cast and Drop retain their existing role and session protections.

## Visual guidance
Apple HIG: [Layout](https://developer.apple.com/design/human-interface-guidelines/layout), [Tab bars](https://developer.apple.com/design/human-interface-guidelines/tab-bars), [Materials](https://developer.apple.com/design/human-interface-guidelines/materials), [Charts](https://developer.apple.com/design/human-interface-guidelines/charts), [Color](https://developer.apple.com/design/human-interface-guidelines/color). Use a small number of stable top-level destinations and preserve content legibility; do not emulate platform effects with a continuously animated blur. Use actual measurements, labelled units, accessible labels and constant hit targets.

## Font
Onest 2.001, SIL Open Font License 1.1. Pinned binary distribution Google Fonts commit `4c1db3aec83c67dd223dd82a68c039cab30917a9`, [upstream license and source metadata](https://github.com/google/fonts/tree/4c1db3aec83c67dd223dd82a68c039cab30917a9/ofl/onest). SHA-256 `966c5c29b4755da84b6854d5c21dd4eaa2420225d0e9874de602de176d4a9f31`, 193056 bytes, one variable weight asset (100–900), verified Russian incl Ё/ё, digits and metric symbols and OpenType tnum. Font is bundled offline; Panel exposes only the exact read-only local asset under same-origin CSP. System fonts remain fallback. License in `android/app/src/main/assets/panel/OFL-Onest.txt`.

## Test journeys
360dp screenshots: initial/active five tabs, monitor, graphs, OLED and remote. Widget tests check monitor access from another tool, nested back, stale sample race, separated process/device RAM, remote ordering/queue bounds and unchanged key location, no scroll, OLED opt-in and missing data. Browser smoke checks 360px navigation, local font, actual role constraints, status stale handling, cast and LAN tasks. Physical Mi8, TCL and Safari tests remain necessary before release claims.
