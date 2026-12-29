# Third-party notices

This project is an unofficial desktop port built on
[alphaTab](https://github.com/CoderLine/alphaTab) (Copyright © Daniel Kuschny and
Contributors), used via the published Maven artifacts `net.alphatab:alphaTab-core` and
`net.alphatab:alphaSkia*`. AlphaTab is licensed under the **Mozilla Public License 2.0**;
see `LICENSE`. The alphaTab logo in rendered scores must remain visible (alphaTab's
attribution rule, https://alphatab.net/docs/attribution).

Bundled binary assets (copied from the alphaTab repository, each with its licence text next
to it under `core-desktop/src/main/resources/alphatab-desktop/`):

| Asset | Origin | Licence |
| --- | --- | --- |
| `Bravura.otf` | `packages/alphatab/font/bravura/` in CoderLine/alphaTab | SIL Open Font License 1.1 (`Bravura-OFL.txt`, plus `Bravura-FONTLOG.txt`) |
| `default.sf3` | `packages/alphatab/font/generaluser/` in CoderLine/alphaTab | GeneralUser GS License v2.0 (`default-LICENSE.txt`) |

Runtime dependencies (resolved from Maven Central, not vendored): alphaTab-core, alphaSkia
(with its per-OS native libraries), Kotlin standard library and kotlinx-coroutines, and the
JetBrains Compose Multiplatform runtime/UI/foundation libraries (Apache-2.0).
