<div align="center">

<img src="art/icon.svg" width="128" height="128" alt="ReveriePaint Icon" />

# ReveriePaint

[English](README.md) | [简体中文](README_ZH.md)

<p>
  <a href="https://reveriepaint.lanrhyme.top"><img src="https://img.shields.io/badge/Website-reveriepaint.lanrhyme.top-5A6E8A?style=flat-square" alt="Website"></a>
  <a href="https://reveriepaint.lanrhyme.top/docs/"><img src="https://img.shields.io/badge/Docs-User%20Guide-7C8F9E?style=flat-square" alt="Docs"></a>
  <a href="https://github.com/LanRhyme/ReveriePaint/releases"><img src="https://img.shields.io/github/v/release/LanRhyme/ReveriePaint?color=5A6E8A&style=flat-square" alt="Release"></a>
  <a href="https://mirrorchyan.com/zh/projects?rid=ReveriePaint&os=android"><img src="https://img.shields.io/badge/MirrorChyan-Fast%20Download-5A6E8A?style=flat-square" alt="MirrorChyan"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2023%2B)-5A6E8A?style=flat-square" alt="Android Version">
  <img src="https://img.shields.io/badge/Arch-arm64--v8a-7C8F9E?style=flat-square" alt="Architecture">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-8D9E8F?style=flat-square" alt="License"></a>
  <a href="https://afdian.com/a/LanRhyme"><img src="https://img.shields.io/badge/Afdian-@LanRhyme-946ce6?style=flat-square" alt="Afdian"></a>
  <a href="https://discord.gg/yUVVJSpMW"><img src="https://img.shields.io/badge/Discord-Join%20Server-5865F2?style=flat-square&logo=discord&logoColor=white" alt="Discord"></a>
  <a href="https://hosted.weblate.org/projects/reveriepaint/"><img src="https://hosted.weblate.org/widget/reveriepaint/app/svg-badge.svg" alt="Translate with Weblate"></a>
  <img src="https://img.shields.io/badge/QQ%20Group-729283213-12B7F5?style=flat-square" alt="QQ Group">
</p>

A native Android digital painting app powered by the Krita image engine and Jetpack Compose

</div>

---

## Official Navigation

- **Official Website**: [reveriepaint.lanrhyme.top](https://reveriepaint.lanrhyme.top)
- **Documentation**: [reveriepaint.lanrhyme.top/docs/](https://reveriepaint.lanrhyme.top/docs/)

---

## Architecture

ReveriePaint utilizes a hybrid architecture:

```
Kotlin / Jetpack Compose UI (Touch interactions and modern UI)
       │ JNI
C++ ReverieCore (Document management and rendering pipeline)
       │ C++
Krita Core Engine (KisImage / KisPainter / KisPaintOp)
```

- **UI Layer**: Jetpack Compose optimized for tablet touch gestures, supporting Material You dynamic colors and custom workspace themes
- **Core Layer**: C++ native engine wrapping Krita brush engines and compositing pipeline, executing rendering asynchronously off the main thread

Android builds use the system zlib for project archives. Keep libz.so out of the prebuilt directories and run `./scripts/check_native_symbols.sh` after refreshing native libraries.

### Windows and Linux desktop preview

The x64 desktop app uses Kotlin Multiplatform, Compose Multiplatform and RevoUI. Android and desktop share viewport transforms and docking in `:workspace-core`, project metadata, print units, active drawing time, brush categories, stroke filters, OKLCH color and shortcut bindings in `:document-core`, and components for Home, Gallery, Settings, canvas creation, workspaces, toolbars, color, layers and brushes in `:studio-ui`. Desktop opens on Home. When you create or open a document, the workspace defaults to Studio. You can also choose Attached or Floating in Settings. The default C++17 desktop build is standalone. The Linux x64 Krita build uses the same image and paint engines as Android for RGB8 paint layers and bundled presets.

With JDK 17, CMake 3.22+, Ninja and a C++17 compiler on your path, run the following from the repository root. On Windows use LLVM-MinGW and `gradlew.bat` in place of `./gradlew`.

```bash
./gradlew :desktop:run
./gradlew :workspace-core:desktopTest :document-core:desktopTest :studio-ui:desktopTest :desktop:test
./gradlew :desktop:distZip
```

The optional `ReveriePaint-linux-x64-krita.zip` includes Krita libraries, paint operations and bundled KPP and MyPaint presets. Build the [required desktop Krita targets](docs/architecture/DESKTOP.md#linux-x64-的-krita-文档与笔刷) first. Use matching Qt 6, KF6, Eigen, Imath and Boost development files, libmypaint, Python 3, binutils and patchelf. Qt, KDE and other system libraries must also be available on the target machine.

```bash
./gradlew -PdesktopKritaBuild=../krita-source/build-desktop :desktop:test :desktop:distZip
```

- **Painting and pen input.** Use layers, selections, transforms (`Ctrl+T`), color adjustments (`Ctrl+M`), guides and liquify. Windows supports Windows Ink and WinTab. Select a protocol or test the pen in stylus settings. Linux uses XInput 2 on X11. The new canvas dialog calculates the layer limit from the canvas size and available memory budget.
- **Brushes.** The portable app includes a searchable library of Android pixel brushes, round markers and color smudge brushes. Set pressure curves, stabilization and quick sliders for each brush. Save favorites, make a copy or export a group without using any of the 64 custom tip slots. The app also imports sampled and round ABR brushes and converts supported KPP presets from Android `.revquill` files, Krita bundles and self-contained KPP files. Search a pack, import selected brushes or remove multiple tips at once. Export a selection as `.revquill` to keep the original desktop settings and include presets for Android. Other brush engines and complex dynamics have [compatibility limits](docs/architecture/DESKTOP.md#在便携版与-android-之间交换笔刷).
- **Projects.** Save editable layers, groups, masks and pattern fills in compatible `.revp` or OpenRaster files. Use `.revp` for animation tracks and keyframes. Export layered RGB8 PSD copies, GIFs, PNG sequences or MP4 video. Keep the original when moving between editors because format extensions and brush engines differ.

See the [desktop guide](docs/architecture/DESKTOP.md) for format limits, portable packages with a JRE, Linux application menu integration and cross-compilation. Infinite canvases still require Android.

### Building with RevoUI

The app uses [RevoUI](https://github.com/ReverieNook/RevoUI) 0.1.3 from Maven Central by default, with the version pinned in `app/build.gradle.kts` and `studio-ui/build.gradle.kts`. Both build modes use the same in-app numeric keypad, continuous corners and toolbar tooltips.

```bash
./gradlew :app:assembleDebug                            # Maven Central
./gradlew -PrevoUiPath=../RevoUI :app:assembleDebug     # Local checkout
```

Point `revoUiPath` at the RevoUI repository root using an absolute path or a path relative to this repository, then omit the property to return to the published version

The desktop app supports the optional `RevoWaveLaunch` API in the local RevoUI checkout.
With that API, the reveal resumes the loading animation, follows the release point on a gallery card and
signals when the floating controls can enter. The published 0.1.3 build still uses the card center and
the library's own start time. To check the selected implementation, look for
`RevoUI source build: wave launch API = true` during configuration.

```bash
./gradlew -PrevoUiPath=../RevoUI :desktop:installDist :desktop:test
```

---

## Key Capabilities

- **Krita Native Brush Pipeline**: Integrated Krita paintop engine with 240+ presets, custom brush studio, and pressure dynamic curves
  - Export individual brushes or groups as `.revquill` to keep per-brush stabilization and quick slider presets, or choose Krita for a compatible `.bundle`
- **Layer & Blending System**: Layer groups, filter layers, clipping masks, alpha lock, and 25 blend modes
- **Stylus & Touch Gestures**: Low-latency pressure adaptation, hover cursor preview, two-finger pan/zoom/rotate, and two-finger tap undo
- **Event-Stream Recording & Auto-Save**: Lightweight binary stroke recording with variable-speed time-lapse playback and background auto-save
- **P2P Collaborative Painting**: EasyTier-powered multi-user real-time canvas collaboration with encrypted P2P direct connection and automatic relay fallback
- **Plugin System**: Supports `.revplugin` extensions for custom shaders/WASM filters, scripted tools/macros/panels, and brush/palette/pattern packs

For detailed technical guidelines, refer to the [User Guide](https://reveriepaint.lanrhyme.top/docs/), [Documentation Index](docs/README.md), [Plugin System Docs](docs/plugin/README.md) (with AI agent skill [.agents/skills/reverie-plugin-dev/SKILL.md](.agents/skills/reverie-plugin-dev/SKILL.md)), [AGENTS.md](AGENTS.md), and [CONTRIBUTING.md](CONTRIBUTING.md)

---

## Plugin System

ReveriePaint supports `.revplugin` extension packages so users can expand filters, tools, panels, and creative assets without modifying the core app:

- **What Plugins Add**: GLES Shader and WASM image filters, QuickJS scripted tools, automation macros, floating panels, and bundled brush/palette/gradient/pattern packs
- **How to Use**: Open **Plugin Manager** from Settings (or open a `.revplugin` file directly) to install, enable/disable, inspect permissions, and remove extensions anytime
- **Safety & Permissions**: Scripts and filters run in isolated sandboxes with explicit permission grants for canvas, layers, files, or network access
- **Plugin Licensing**: Independent non-commercial plugins and pure creative asset packs (`resource_pack`) are exempt from GPLv3 copyleft under the [ReveriePaint Plugin Exception](LICENSE-PLUGIN-EXCEPTION), see [Plugin Policy](docs/plugin/PLUGIN-POLICY.md)

For plugin guides and authoring specs, visit [User Guide](https://reveriepaint.lanrhyme.top/docs/) or [Plugin System Docs](docs/plugin/README.md)

---

## Translations

ReveriePaint uses [Weblate](https://hosted.weblate.org/projects/reveriepaint/) for community translation

Japanese, Traditional Chinese, Spanish, Brazilian Portuguese, Russian and other languages are maintained on Weblate — no Git knowledge needed. See [Translation Guide](docs/community/TRANSLATION.md) and the [Weblate project](https://hosted.weblate.org/projects/reveriepaint/app/) for style guidelines and how to request a new language

---

## Installation & Requirements

### System Requirements

| Platform | What to download and run |
| --- | --- |
| Android 6.0 or later (API 23+) | Install the APK for your device. Choose `arm64-v8a` for 64-bit ARM or `armeabi-v7a` for 32-bit ARM when available. An active pressure-sensitive stylus is recommended. |
| Windows x64 | Extract the entire `windows-x64-portable.zip` package and run `ReveriePaint.exe`. |
| Linux x64 | Extract the entire `linux-x64-portable.zip` package and run `./ReveriePaint` from the extracted directory. Use X11 or XWayland. |

### Download Channels
- [GitHub Releases](https://github.com/LanRhyme/ReveriePaint/releases) lists Android APKs and desktop preview builds. Both portable ZIPs include a Java runtime.
- [MirrorChyan](https://mirrorchyan.com/zh/projects?rid=ReveriePaint&os=android) mirrors stable Android releases.

### Crash Reporting & Privacy
Official builds enable automatic crash reporting by default to help diagnose crashes, uploading only the crash stack trace, device model, OS version, and current page/tool tag
**No artwork content, filenames, account credentials, ad IDs, or location data are ever collected**, and you can disable it anytime under Settings -> Privacy & Diagnostics (which also clears the local installation ID)

For the complete field list and retention policy, see [docs/community/PRIVACY.md](docs/community/PRIVACY.md), and for self-hosted builds you can pass `-Ptelemetry=false` (or omit `TELEMETRY_ENDPOINT`) for a completely offline build

---

## Contributors

Thanks to everyone who contributed to ReveriePaint:

<a href="https://github.com/LanRhyme/ReveriePaint/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=LanRhyme/ReveriePaint" alt="Contributors" />
</a>

Check out [CONTRIBUTING.md](CONTRIBUTING.md) to learn how to get involved

---

## Community Relay Nodes

ReveriePaint's collaborative painting uses EasyTier for P2P networking, when direct NAT traversal is restricted, encrypted traffic is forwarded through community relay nodes

If you have an idle VPS and would like to contribute bandwidth to the community, please follow [docs/community/COLLAB-RELAY-CONTRIBUTE_EN.md](docs/community/COLLAB-RELAY-CONTRIBUTE_EN.md) and submit your node via the [Relay Node Issue Template](https://github.com/LanRhyme/ReveriePaint/issues/new?template=relay_node_en.yml)

---

## Sponsorship

ReveriePaint is maintained by independent creators and community contributors, if you enjoy using ReveriePaint, consider supporting development via Afdian:

- **Afdian**: [afdian.com/a/LanRhyme](https://afdian.com/a/LanRhyme)

---

## License & Credits

- **Application Source**: [GPL-3.0-or-later](LICENSE) with [ReveriePaint Plugin Exception v1.0](LICENSE-PLUGIN-EXCEPTION)
- **Image Engine**: [Krita](https://invent.kde.org/graphics/krita) (GPL-3.0)
- **Icon Assets**: [Tabler Icons](https://tabler.io/icons) (MIT)

---

## Community & Support

- **Official Website**: [reveriepaint.lanrhyme.top](https://reveriepaint.lanrhyme.top)
- **Documentation**: [reveriepaint.lanrhyme.top/docs/](https://reveriepaint.lanrhyme.top/docs/)
- **Discord**: [discord.gg/yUVVJSpMW](https://discord.gg/yUVVJSpMW)
- **QQ Group**: 729283213
- **Issues & Suggestions**: Submit feedback on [GitHub Issues](https://github.com/LanRhyme/ReveriePaint/issues)
