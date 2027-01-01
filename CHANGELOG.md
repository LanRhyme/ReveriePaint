# ReveriePaint Changelog

[English](CHANGELOG.md) | [简体中文](CHANGELOG_ZH.md)

## [v2.0.0-Preview2] - 2027-01-02

**Android installation** — Preview2 updates Preview1 in place and can still run alongside the separate 1.x app

**Back up first** — Use copies when exchanging projects, as some brushes and effects can look different across platforms

**Desktop limits** — Keep using Android to draw beyond the frame or paint together in a shared session

### Features
- **Desktop brushes** — Choose from 239 built-in presets, including wet paint, sketching, hatching and curves, and edit pressure, tilt, speed and stroke endings in Brush Studio
- **Pen tablets** — Switch between automatic detection, Windows Ink and WinTab on Windows, and use pressure, tilt and the pen eraser on supported Windows and Linux tablets
- **Brush exchange** — Preview and select compatible ABR and KPP brushes, import animated GIH tips and share presets with their textures and tips across devices
- **Comics and vector lines** — Split and reshape comic panels, erase strokes up to intersections, join lines and adjust their width after drawing
- **Layers** — Use pass-through groups, group masks and saved local selections, edit outlines and liquify multiple layers together
- **Animation** — Draw on multiple tracks, insert inbetweens, edit camera movement and sound, and export MP4, animated WebP or a storyboard PDF
- **Time-lapse** — Record a painting session, replay it from the canvas or gallery and export a selected range with an optional watermark
- **Infinite canvas exchange** — Open supported static Android projects as fixed-size layered copies on desktop, or export a new REVP copy to keep drawing beyond the frame on Android

### Bug Fixes
- **Windows tablets** — Fixed a crash when opening a canvas with some WinTab drivers (by @Rayytra in #392)
- **Pen strokes** — Improved pressure capture on quick taps, consecutive strokes and the first stroke after a brief pause in the interface
- **Project compatibility** — Restored transparency masks in older Android projects and pass-through groups in autosaved copies, and kept text editable after cropping or resizing the canvas
- **Brush imports** — Stopped conflicting ABR tip identifiers from selecting the wrong brush tip and preserved spacing, pressure and non-English asset names in compatible presets
- **Controls** — Fixed doubled percent signs, stale hover cursors and unexpected view movement during two-finger undo

### Improvements
- **Canvas capacity** — Desktop canvas and layer limits now follow available memory, with separate indicators for the size of one layer and the number of layers you can still add
- **Workspace** — Drag the foreground color onto the canvas to fill, customize toolbar icons and use the same transform controls across devices
- **Gallery and backup** — Keep up to 2,048 works in the desktop gallery and back up or restore selected original REVP files locally

## [v2.0.0-Preview1] - 2026-12-30

**Android installation** — This preview uses a separate package, `top.reverienook.paint`, so it can run alongside 1.x without automatically copying projects or settings

**Before you try the preview** — Back up your artwork separately and use copies when moving projects between Android and desktop, as some layer effects and brush settings may change

**Desktop limits** — The desktop preview supports only part of the Krita brush and painting features available on Android, so keep using Android for infinite canvases, collaborative drawing and keyframe animation

**Platform testing** — We tested the Windows build under Wine64 on Linux, and native Windows and physical pen tablets still need testing

### Features
- **Desktop preview** — Paint on Windows x64 and Linux x64 with a choice of three layouts, including a studio workspace with dockable panels and custom shortcuts
- **Brush materials** — Import multiple textures and brush tips at once on desktop and use compatible ABR samples as secondary tips for dual brushes
- **Layer editing** — Combine groups, transparency masks, saved selections and editable filter layers on desktop
- **Layer comps** — Save variations in layer visibility, opacity and blending on desktop, preview them and export one as a PNG or all as a numbered ZIP archive
- **Layer animation** — Draw one frame per layer on desktop with onion skins and export an animated GIF or a PNG sequence

### Bug Fixes
- **Android dual brushes** — Fixed the secondary tip disappearing when texture and dual brush were enabled together
- **Android text layers** — Fixed editable text returning to the wrong layer when several layers shared a name
- **Android filter layers** — Fixed the canvas freezing when undoing or redoing changes to filter settings

### Improvements
- **Project exchange** — Open compatible static REVP and OpenRaster projects on desktop and exchange supported layers with Krita and Photoshop through KRA and PSD copies
- **Drawing recovery** — Desktop saves recovery copies during pauses in drawing and waits for you to finish a stroke or layer opacity adjustment
- **Settings transfer** — Bring compatible shortcuts, pressure settings and color palettes from Android to desktop using a local settings backup

## [v1.17.2] - 2026-12-29

**v1.17.2 Hotfix** — This update fixes a crash on scrollable screens

### Bug Fixes
- **Settings and notices** — Fixed a crash that could occur when a button or value wrapped below its label in a scrolling list

## [v1.17.1] - 2026-12-27

### Features
- **Nested albums** — Create and move albums within other albums, preview artwork from subalbums on their covers and sync the folder structure and covers over WebDAV
- **Brush settings** — Each brush can use its own stabilization and quick slider presets or follow your global settings
- **Brush sharing** — Share individual brushes or groups in RevQuill format to keep your custom settings, or export them in Krita format
- **Canvas navigation** — Drag the viewport frame in the reference window’s canvas preview to pan your drawing, or straighten and center the preview without moving the canvas
- **Precision input** — Tap a value to enter exact sizes, colors, brush settings and animation timing with the new number pad
- **Lenovo stylus feedback** — On supported ZUI devices, Lenovo’s second-generation Pro stylus provides brush-specific haptic feedback and a short pulse when switching tools (by @USS-LongIsland in #373)

### Bug Fixes
- **Brush imports** — Large imports use less memory, and if loading an imported brush is interrupted, the app falls back to a built-in brush on the next launch
- **Pen buttons** — Fixed the third side button on the Wacom Pro Pen 3 triggering two actions and Wacom pens being mistaken for a connected S Pen
- **HSV color picker** — The visible corners of the color field and strips now match the area you can tap

### Improvements
- **Transforms** — Drag outside the box to move artwork and use the separate rotation handle to turn it, with outlines that switch between black and white against the artwork
- **Studio workspace** — Dock the quick brush bar horizontally or vertically and open the brush library without unlocking the layout
- **Tools and panels** — Horizontal and vertical toolbars now show hover hints, panel corners are smoother and layer switches are easier to see

## [v1.17.0] - 2026-12-24

### Features
- **Infinite canvas (Beta)** — Choose the new preset to draw beyond the starting frame, alone or in a shared room, and find infinite projects by their gallery badge
- **Room votes** — Members can vote to remove another member, including the host, and a new host takes over when needed
- **Holiday surprises** — Look for seasonal gifts, Christmas snow and an April Fools’ chase on the home and gallery screens

### Bug Fixes
- **Room stability** — Reduced crashes when leaving a busy room, removing layers or undoing changes to layer groups
- **Joining rooms** — Joining a room protects the local drawing until the shared canvas is ready, and only members who have finished syncing can take over as host
- **Redo** — Fixed a crash when repeatedly redoing edits such as liquify strokes
- **Animation** — Fixed lingering onion skins during playback, misplaced frame copies, missing pasted content and incorrect thumbnails
- **Split screen** — Fixed gaps and misaligned strokes when a tablet changes display density in split screen
- **Brush controls** — Fixed the eraser staying active after switching back to the brush in mirror mode and the three-finger preview lingering after release

### Improvements
- **Canvas display** — Fine lines and textures stay clearer when zoomed out, with less flicker while drawing and zooming
- **Infinite projects** — Layer edits and fills work across the starting frame, and exports and thumbnails better reflect artwork outside it
- **Stabilization** — Reduced trailing lines at pen lift while keeping high-strength smoothing effective, and extended brush stabilization to vector layers
- **Fill opacity** — The paint bucket and gradient tools remember their own opacity independently of the brush, with the side slider following the active tool
- **3D references** — Large models load in the background to keep the canvas responsive when reopening a project
- **Layers and timeline** — New layers appear above collapsed groups or at the top of expanded groups, and the animation timeline can dock in the studio workspace
- **Accent colors** — Custom colors keep their original shade, with text and icons adjusted for contrast

## [v1.16.0] - 2026-12-22

### Features
- **Studio workspace for tablets** — Dock or float the canvas, panels and toolbars, group panels into tabs and save layouts to use again (by @LanRhyme in #353)
- **Layout picker** — Preview layouts and adjust floating bars on first launch or after upgrading, with a one-time option to keep your current settings
- **Vector layers** — Keep brush texture while trimming lines to intersections, joining endpoints, adjusting line width or moving selected strokes, then reopen the project to keep editing (by @LanRhyme in #350)
- **Reference layers** — Set a paint or vector layer as the source for fills and use it when picking colors or selecting areas with the magic wand or similar color tool
- **Scheduled backups** — Choose a local folder for daily or weekly backups that keep older copies and include all categories except time-lapse
- **WebDAV folders** — Choose a sync folder on your server and create missing subfolders on connection without moving existing files

### Bug Fixes
- **Cut to new layer** — Merging now waits for you to confirm or cancel the transform so the cut pixels stay intact
- **Symmetry axis** — Transforming artwork leaves the axis in place, confirming keeps manual axis adjustments and canceling restores the original position and angle
- **Keyboard shortcuts** — Releasing one modifier or interrupting a drag now respects the keys still held down, preventing accidental strokes
- **Collaborative drawing** — Undo and redo now restore layer order, groups and the contents of layers before a merge
- **Reference panel** — The background follows the canvas setting and the top-left corner stays fixed when resizing from the bottom right (by @LanRhyme in #352)
- **Tutorial** — Highlights now wait for the toolbar to settle before pointing out controls (by @LanRhyme in #352)

### Improvements
- **Docking controls** — Preview split and tab positions while dragging, hold Shift to pause snapping and let tools and sliders rearrange to fit available space (by @LanRhyme in #353)
- **Canvas setup** — Presets and size controls adapt to the available width and keep your edits when you rotate the device (by @LanRhyme in #352)
- **Drawing controls** — Settings, brush and layer panels share a consistent look, and the Quick Color bar supports dragging and animated collapse again (by @LanRhyme in #352)
- **Brush imports** — Check the source format and possible differences in pressure, texture and blending before importing brushes from other apps
- **Plugin files** — Plugins can open files beyond the previous size limit and retain the source file until Save As finishes

## [v1.15.1] - 2026-12-20

**v1.15.1 Hotfix** — This update addresses unexpected exits during long drawing sessions and freezes while adjusting brushes

### Bug Fixes
- **Drawing stability** — Fixed a crash that could occur after many strokes on some Android devices
- **Brush controls** — Reduced freezes when resizing brushes and fixed a crash that could occur when a brush slider bounced back
- **Complex brush tips** — A circular cursor replaces overly complex tip outlines to prevent crashes when switching brushes, without changing the stroke
- **Selections** — Reduced memory use on large canvases and kept selection controls available if the preview cannot be drawn
- **Gallery and palettes** — Fixed crashes when refreshing the gallery during a save or opening the camera when no camera app is available
- **Tablet compatibility** — Switched to a safer stroke preview on the Lenovo TB-J607F running Android 12 and the SQ-SMARTH-Y3 running Android 13

### Improvements
- **Diagnostics** — On Android 11 and later, exported logs can show recent exit reasons and the last sampled drawing state when available
- **Error reports** — Corrected crash times across time zones and improved how freezes with different causes are grouped

## [v1.15.0] - 2026-12-20

### Features
- **Pigment mixing** — Enable realistic mixing for layered strokes, watercolors and smudging on the same layer when you create a project (by @LanRhyme in #340)
- **Floating mixing palette** — Test, mix and pick colors with 12 independent steps of undo and redo, leaving your artwork untouched (by @LanRhyme in #340)
- **Layer comps** — Save layer visibility and optional opacity and blend settings in More Layers, preview comps with a 3D page turn and export as PNG or ZIP
- **Brush credits and export** — Edit the author, version and description, then export or share a group or a selection of brushes with individual credits, tips, textures and groups intact
- **Floating top bar** — Search the full Quick Actions catalog to add Cut, Copy, Paste, plugin actions and more, then scroll horizontally or vertically to reach additional buttons
- **Fit canvas to screen edges** — Enable this option in Interface & Layout to remove extra margins while keeping the entire artwork in proportion
- **Plugin controls** — Plugins can read gamepad sticks and triggers and run built-in actions with your permission

### Bug Fixes
- **Clear layer** — Clearing a layer can be undone again and is disabled during unfinished edits such as transforms
- **Brush restoration** — Fixed a case where restoring settings in Brush Studio after deleting or importing brushes could change a different brush
- **Plugin layer updates** — Fixed stale layer information after switching layers and delayed canvas updates after batch edits

### Improvements
- **Drawing with many layers** — Reduced pauses between strokes when drawing in quick succession
- **Accidental edits** — Clear Layer now has its own icon, and deleting or resetting a brush shows its name and asks for confirmation
- **Built-in 3D models** — Improved joint movement in the human and cat models, especially the hind legs of the sitting and resting cat
- **Translations** — Added Japanese, Traditional Chinese and Cat language text for layer comps, brushes, animation, shortcuts and more

## [v1.14.2] - 2026-12-18

### Features
- **Transform keyframes** — Animate the position, scale and rotation of layers and groups, drag the pivot and fine-tune transitions with custom Bézier curves
- **Textured lasso fills** — Enable Texture Overlay on the Shape Fill brush to fill a shape with paper grain or a custom texture that stays aligned across strokes
- **Stroke smoothing** — Try Dynamic Brush, Stabilizer and Pixel Perfect modes, or adjust the speed threshold for weighted smoothing
- **Shape tools** — Snap to symmetry guides, draw from the center, duplicate shapes in place and choose from nine transform reference points
- **Layer and selection actions** — Duplicate an entire layer group or erase the selected area in one tap
- **Stylus and keyboard shortcuts** — Assign stylus side buttons and volume keys independently, bind more filter actions and zoom around the pen tip

### Bug Fixes
- **Canvas display** — Reduced jagged edges when zooming out and fixed visible seams when zooming in
- **Selection smoothing** — The shortcut now uses the radius set in the panel and smooths narrow inward notches
- **Layer operations in plugins** — Fixed inconsistent layer information and added checks to prevent batch edits from affecting the wrong layers
- **First-launch setup** — Kept the confirmation button in view and made scrollable content easier to spot

### Improvements
- **QuickShape** — Enabled by default while preserving your existing choice, with smoother shape transitions, more responsive dragging and continued editing after lifting the pen
- **Stylus settings** — Prioritized connected, enabled and matching devices, grouped other devices in a dropdown and simplified setup dialogs
- **Themes and icons** — Preset and custom colors now adapt to light and dark themes using the same method as wallpaper colors, with clearer toolbar and layer icons
- **Shading and animation** — Removed the built-in Shading Assist tool and the AI label on tweening, while keeping existing shadow layers and plugin model support
- **Translations** — Improved plural forms and filled gaps in Japanese, Traditional Chinese and Cat language translations (by @ChinsaaWei in #331)
- **Translation contributions** — Added a Weblate link and contribution instructions to the README (by @ChinsaaWei in #332)

## [v1.14.1] - 2026-12-16

### Features
- **Color picker actions** — Choose whether the color picker stays active, returns to the previous tool or switches to the brush after sampling
- **First-launch setup** — Choose Studio Home or a gallery-only layout at first launch, preview interface and text sizes, and adjust them separately later in Settings
- **Filter library and image import** — Open the filter library from the toolbox and import images from the More Layer Types menu in the Layers panel
- **Canvas slider styles** — Choose from four styles for the brush size, opacity and flow sliders beside the canvas

### Bug Fixes
- **Liquify contours and edges** — Fixed small bumps after repeated Liquify pushes in the same direction and brief gaps along edges while dragging
- **Project saving on ARM64** — Fixed projects failing to save on some devices running in ARM64 compatibility mode
- **Switching artwork** — Prevented unfinished imports, paste operations, transforms and filter previews from affecting another project after switching artwork
- **Layer thumbnails** — Fixed incorrect thumbnails after reordering layers with the same name or undoing changes
- **App language** — Fixed daily quotes and release notes ignoring the app language on some devices

### Improvements
- **Silk Veil and dark mode** — Home and Settings now share a single-color animated background with deeper dark tones, an optional tint from the featured artwork and Silk Veil in place of Stardust
- **Background performance** — Animated backgrounds require less processing on large screens and refresh less often on low battery, and the default animation switches off if it keeps stuttering
- **Liquify sharpness** — Sharpened linework after Liquify edits
- **Tablet settings** — Adjusted column widths and spacing in Settings on landscape tablets
- **Memory details** — Memory details now show canvas and animation caches separately, and clearing caches frees more temporary data while preserving artwork and undo history
- **Project stability** — Made autosave, time-lapse recording, undo and redo more reliable when switching projects

## [v1.14.0] - 2026-12-15

### Features
- **Studio Home & Shader Art Backdrop**: Added a new Studio Home page with an optional AGSL flowing shader backdrop (`Watercolor`, `Stardust`, `Paper Ripple`), customizable drag-and-drop cards (Continue Painting easel & draft switcher, Creation Rhythm heatmap, Daily Quote, Quick Canvas, Studio Shortcuts, Favorite Brushes, Color Inspiration with artwork/harmony palettes, and Studio Overview), and a Startup Landing Page preference (Studio Home / Gallery)
- **Built-in Plugin Market**: Integrated Plugin Market browsing directly in-app (`ReverieNook/ReveriePaint-Plugins`) with search, category & update filters, bilingual README preview, custom index source support, two-step install permission confirmation, and monochrome plugin icon theme tinting; extracted the built-in countdown window into the standalone sample plugin `top.lanrhyme.countdown`
- **Controllable Studio News**: Upgraded the Studio News card and viewer to pull live remote announcements (Cloudflare Workers Static Assets + D1) with multi-item carousel, cover thumbnails, Markdown details, deep links to Plugin Market / Changelog / App Update, and automatic offline changelog fallback
- **Plugin Home Widgets & Partial Image Stamping**: Allowed `script_js` plugins to declare and render interactive widgets on Studio Home, and added `layers.stampImage` Host API for partial image stamping on large canvases (Refs #316)
- **MyPaint Brush Zip Import**: Added support for importing zipped MyPaint brush packages with group association and icon preservation (Refs #317)

### Bug Fixes & Improvements
- **Android API 23 Compatibility & Home Efficiency**: Replaced `BrushImportPipeline#putIfAbsent` to fix `minSdk 23` compatibility, and optimized Studio Home card loading, plugin widget lifecycles, and shader backdrop power consumption

## [v1.13.1] - 2026-12-14

### Features
- **Plugin System Enhancements**: Added persistent plugin settings pages, dynamic panel icons & collapsed status, 12 new native UI widgets, live panel resize/anchoring, stylus pointer/button & background event hooks, hold shortcuts, and tool/options/guide APIs — see [Plugin Docs](docs/plugin/README.md) and [Official Guide](https://reveriepaint.lanrhyme.top/docs/) for details
- **Unified External Floating Panel Bar**: Moved floating panel drag handles outside and centered 3dp above Quick Color, Quick OKLCH, Reference, and Plugin panels with width-proportional translucent styling, tap-to-collapse anchored at top-center, animated collapse/expand for the Reference panel, and externalized drag bar & pin/close controls for pinned/free-floating Layer, Brush, and Color panels
- **Top-Right Scroll Indicator**: Ported and refined `ReScrollIndicator` / `ReTopRightScrollIndicator` across Gallery, New Canvas, Templates, Settings, Export, Dialogs, and long-scroll Layer/Brush panels (shown only on long scroll ranges)
- **Anonymous Daily Active User Check-in**: Added a silent daily startup version check against MirrorChyan (`MainActivity.onStart`, release builds only) and documented it in `docs/community/PRIVACY.md`
- **Plugin License Exception**: Added `LICENSE-PLUGIN-EXCEPTION` (ReveriePaint Plugin Exception v1.0) and `docs/plugin/PLUGIN-POLICY.md` clarifying licensing for non-commercial, internal, commercial plugins, and creative resource packs

### Bug Fixes
- **Solo Mode Real-Time Strokes**: Fixed indirect/wash brushes not showing real-time strokes in solo mode by compositing `temporaryTarget()` and switching solo projection to incremental dirty-rect updates (Closes #313)
- **Layer List Scroll Retention**: Hoisted layer list scroll state to `PaintingPage` so switching to layer sub-pages or toggling the Layer panel preserves scroll position (Closes #314)
- **Plugin WebView Native Widgets & Focus Guard**: Automatically replaced `<select>` and `<input type="color">` inside plugin WebViews with native Morandi `ReDropdownMenu` and `FullColorPickerDialog`, injected base Morandi styling, and cleared sticky DOM focus on pointer release (Closes #315)
- **Main-Thread Brush ANR & Front-Buffer ROM Guard**: Offloaded native brush preset meta queries off the main thread to eliminate ANR hangs, expanded `FrontBufferProbe` vendor ROM exclusion rules for problematic OPPO/Samsung Android 12–13 devices, and renamed the global prediction toggle to "Front-buffer prediction" with compatibility notes across all locales
- **Quick OKLCH Container**: Removed hardcoded dark background, corner clipping, and hairline border from the 2D L-C slice container in `QuickOklchWindow`

## [v1.13.0] - 2026-12-13

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **`.revplugin` Plugin System**: Added native plugin support with sandboxed execution and granular permission prompts, covering GLES Fragment Shader filters, WASM pixel algorithms (`wasm3` runtime with timeout watchdog and `wasm.run` JS+WASM bridge), QuickJS automation scripts, custom tools, floating panels, dialogs, sandboxed WebView UI, asset pack imports (brushes, palettes, gradients, patterns), global shortcuts, quick actions, and a built-in script console
- **Stylus Pressure Smoothing**: Added a Pressure Smoothing slider (`0%–100%`) below the Global Pressure Curve in Stylus Settings to dampen rapid pressure spikes in time independently of stroke stabilization

### Bug Fixes
- **Text Layers & Typography Editing**: Locked the Text tool when selecting a text layer with unsupported raster actions disabled, isolated hit-testing to the active text layer while honoring ancestor group visibility, fixed arm64 TBI tagged-pointer negative layer IDs, and resolved async commit/layer-switch/undo races (#309, #311)
- **Multi-Select Layer Drag**: Fixed right-swipe multi-selected layers collapsing back to a single layer on long-press drag (#312)
- **Gallery Adaptive Columns**: Switched gallery card grids to container-constrained adaptive columns so layout updates smoothly across split-screen, orientation, and sizing changes (#306)
- **Selection, Filters & Brushes**: Fixed Magic Wand feather shrinking and expand/contract slider baseline jumps, added `inverseOver` unmixing to Color to Alpha to protect dark lineart, and fixed Wet brush and MyPaint preset stroke previews
- **External Brush Import & Custom Groups**: Fixed brush group creation/validation in external import and brush creation dialogs with stable ASCII group IDs (#302)

### Improvements
- **High-Zoom Rotated Grid & Front-Buffer**: Optimized pixel grid and front-buffer rendering performance under 45° rotated high-zoom canvas views
- **Localization Coverage**: Extracted hardcoded core/model user strings into Android string resources (`@StringRes`), moved Krita brush translations to load dynamically from assets, added a CI i18n check, and synced English, Simplified Chinese, Traditional Chinese, Japanese, and Cat translations

## [v1.12.4] - 2026-12-09

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Settings Search & Reorganization**: Added full-text and Pinyin search to Settings with auto-scrolling and highlight on jump, and split out dedicated Interface & Layout and Privacy & Advanced subpages
- **Complete Backup & WebDAV Sync**: Expanded local backup and WebDAV sync to cover custom fonts, reference metadata, 3D models, brush edits and thumbnails, custom wallpapers and icons, canvas presets, stats, auto-save history, S Pen Air Actions, and optional time-lapse videos, with smart cross-device merging, restore conflict policies, integrity verification, size estimation, and progress display
- **Centered Eyedropper Ring**: Switched the default eyedropper style to Centered with an adaptive contrast crosshair, and added Eyedropper Style (Centered / Classic) and Eyedropper Offset (Off / Top / Top-Left / Top-Right) controls in Color Settings
- **Zoom & Rotation Indicator Toggle**: Added a setting under View Display to hide the top zoom percentage and rotation angle popup when transforming the canvas

### Bug Fixes
- **Floating Panel Edge Anchoring**: Floating windows, pinned main panels, and toolbars now re-anchor to the nearest screen edge across orientation changes, split-screen resizing, and collapsing, fixing off-screen drift and overwritten portrait/landscape positions while persisting reference and countdown window locations
- **Stylus Button Brush/Eraser Switching**: Reduced the delay when toggling between brush and eraser via a stylus side button and fixed stroke corruption or delayed cursor sizing when touching down immediately after switching
- **Phone Gallery Card Sizing**: Switching between Compact, Standard, and Large card sizes on phones now properly lays out 3, 2, or 1 columns instead of staying single-column
- **Unpainted Transparency Masks**: Saving and reopening a project with an unpainted transparency mask no longer turns the entire mask black

### Improvements
- **Faster Startup & Lower Memory Usage**: Brush resources now load lazily on demand and sync incrementally without blocking canvas entry, while thumbnail and brush preview caches use significantly less memory
- **Large Brush Performance Guard**: Added a View Display toggle (enabled by default) that limits stroke density on oversized brushes to keep fast strokes smooth
- **Long-Press Eyedropper Auto-Return**: Long-pressing to pick a color on the canvas or reference window now automatically returns to the brush tool
- **Quick Actions & Brush Popups**: Quick Actions supports configurable per-row/column item limits (3–16) with vertical scrolling when needed, unified capsule spacing with Quick Brush, and anchored collapse/expand around the drag handle
- **Simplified Shape Tools**: Removed standalone line, rectangle, ellipse, polygon, polyline, and path entries now covered by the unified Shape tool
- **About & Support Prompts**: Expanded third-party open-source licenses to 28 entries with clickable project links, added a Disclaimer dialog, removed the MirrorChyan card from About, refined sponsor reminder copy, and added an optional GitHub star prompt after updates

## [v1.12.3] - 2026-12-07

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Album 3D Flip View**: Browse an album as a physical art book with drag-to-turn pages, free view rotation and zoom, tap-to-open artwork, page reordering, and the first page as the cover
- **Enclose & Fill Erase Mode**: The enclose-and-fill tool can now erase the enclosed area instead of filling it, switchable from its panel

### Bug Fixes
- **Shape Tool Handles**: Shape control points are now picked up and dragged accurately without offset
- **Brush Group Export & Delete**: Exporting or deleting a brush group no longer freezes the app
- **Legacy Project Dates**: Projects saved by older versions now show the correct creation time

### Improvements
- **Safer Deletion**: Deleting artworks, albums, or multiple items now asks for a long-press confirmation
- **Drop-down Menus**: Menus that are longer than the screen fade at the edges to show there is more to scroll
- **Faster Enclose & Fill**: Filling starts right after the lasso is closed, noticeably quicker on large canvases
- **Tool Panel Motion**: Expanding and collapsing tool panel properties now morphs smoothly in both directions
- **Gallery Long-press Menu**: Simplified the artwork long-press menu
- **Stylus & Tablet**: Localized the stylus brand and model lists and their setup dialogs, and external tablet support is now off by default

## [v1.12.2] - 2026-12-05

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Gradient Map Swatches**: Save the current gradient map as a swatch, import gradient files from Krita and GIMP, and export swatches to a file
- **UI Corner Radius Setting**: Theme settings gained a global corner radius slider that panels, cards, dialogs, and segmented selectors now follow
- **Quick Color Memory**: The third tab of the quick color panel now keeps remembered colors with a one-tap clear

### Bug Fixes
- **Clipping Mask & Transparency Mask**: A layer with a transparency mask keeps its mask working after being set as a clipping mask
- **Liquify Brush**: The built-in liquify brush now pushes strokes as expected instead of leaving semi-transparent areas opaque
- **Countdown Input**: Pressing backspace in the countdown timer input no longer deletes the selected layer
- **Layer Group Editing in Collaboration**: Layer groups can be moved, transformed, and liquified again in collaborative sessions
- **Text Tool Mis-touch**: A text layer is now created only after a confirmed tap, avoiding accidental layers from pinch-zoom and system gestures
- **Template & Project Format Detection**: Opening projects and importing templates now detects the real format from the file header, fixing black thumbnails and unrecognized templates without a file extension
- **Smudge Brush Settings**: Switching brushes in one batch no longer drops smudge parameters
- **Popup & Shadow Polish**: Fixed dialog width clamping order, layer pop-up exit animation, and shadow clipping

### Improvements
- **Unified Corner Radius**: Panels, menus, segmented selectors, and notice bars now share the global corner radius tokens
- **Refreshed Menus, Dialogs & Motion**: Unified divider colors, anchor drop-down menus, dialog surfaces, and animation specs across the home, canvas, layer, brush, and animation screens
- **Drawing Guide Panel**: Simplified interaction hierarchy with explicit close actions, angle presets, and grouped resets
- **Faster Guides**: Grid and isometric guides now clip analytically, reducing redraw cost while rotating (by @LanRhyme in #287)
- **Default Custom Brush Base**: New custom brushes now start from the basic size preset
- **Localization**: Completed Japanese, Traditional Chinese, and Cat translations for the new strings

## [v1.12.1] - 2026-12-02

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Puppet Warp**: Added silhouette-conforming mesh deformation in the Transform tool with draggable pins, pin rotation controls, Z-depth overlap ordering, adjustable mesh density, and multi-layer support (#224)
- **Liquify Symmetry Mode**: Liquify strokes now follow Mirror, Radial, and Kaleidoscope drawing guides with proper chiral mirroring (#247)
- **Paired Transparency Masks & PSD Import**: Upgraded transparency masks to native non-destructive masks with paired layer/mask thumbnails, visibility toggles, and mask preservation when importing PSD layer groups (#238)
- **Animation Camera, X-sheet, Cycles & Auto Coloring**: Added X-sheet timing view, animated camera panning/zooming/rotation with keyframe preview, exposure cycles, cross-frame color fill propagation, and curvature-preserving inbetweening (#277)
- **Animated WebP & Export Controls**: Added Animated WebP export (lossy and lossless with alpha), playback-range export, custom solid backgrounds, GIF loop count and dithering, and single-frame PNG export
- **Nested Preset Bundles**: Importing brush bundles now preserves preset groups organized in nested subdirectories (#282)

### Bug Fixes
- **Graphics Tablet Stability & Cursor Fix**: Switched default handling to System Native Stylus so standard tablets like XP-Pen Deco Fun keep working reliably after USB prompts, improved HID coordinate decoding, and eliminated duplicate overlapping cursors
- **Animation Playback Sync & Thumbnail Polish**: Synced long animation playback timing to the audio clock, improved playback smoothness on large canvases, and fixed stale frame thumbnails and drag-reordering visual jumps

### Improvements
- **Refined Animation Panels & Dialogs**: Restyled animation toolbars, settings cards, and dialogs with responsive portrait and landscape bar layouts
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for Puppet Warp, animation camera and X-sheet features, transparency masks, WebP export, and graphics tablet diagnostics

## [v1.12.0] - 2026-12-01

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Animation Timeline Overhaul & Dual-View Workflow**: Switch between a streamlined Flipbook strip and a full multi-track timeline with draggable ruler playback range handles, Loop / Ping-Pong / Once playback modes, per-track onion skin toggles, explicit blank frame indicators, and separate Clear / Delete / Ripple Delete actions (#239)
- **Integrated Audio Tracks & MP4 Audio Mixing**: Moved audio tracks into the timeline with waveform display, mute and volume controls, non-destructive left/right edge trimming, loop resynchronization, and automatic audio mixing in exported MP4 videos
- **Stylus Tip Position Calibration**: Added tap-to-calibrate and fine-tuning controls to compensate fixed pen nib offsets caused by magnetic cases or magnetized styli
- **Live Canvas Size Preview & Slide Tolerance**: Added a centered circular brush and liquify size/opacity preview while adjusting sliders, plus horizontal slide gestures on the canvas to adjust fill and quick-selection tolerance in real time
- **Direct Layer Paste & Auto Transform**: Pasting content now lands directly on the active layer and enters transform mode automatically, while brush blend modes clearly distinguish brush-supported and layer-only modes

### Bug Fixes
- **Trailing Blank Frame & Playback Sync**: Fixed tapping timeline cells creating unwanted blank frames, eliminated empty context menus, ensured deleting trailing frames immediately shortens animation length and playback loops, and improved animation frame-rate pacing (#239)
- **Stylus Stability & Cursor Alignment**: Fixed a startup stroke crash on vivo devices and aligned hover cursor orientation with barrel rotation strokes
- **Collab Replay & Unsaved Exit Guard**: Preserved brush blend modes and Porter-Duff fallbacks during collaborative replay and updated the unsaved-exit confirmation into a centered hold-to-discard card

### Improvements
- **Timeline Layout Avoidance & Selection Polish**: Bottom tool panels and confirmation bars now automatically yield space to the open animation timeline, with smoother, sharper selection marching ants
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for the overhauled animation timeline, audio controls, stylus tip calibration, and blend mode badges

## [v1.11.4] - 2026-11-29

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Xiaomi Focus Pen Pro Barrel Rotation**: Added barrel roll support for Xiaomi Focus Pen Pro so main canvas strokes, Brush Studio test pad, and hover brush outlines rotate smoothly with the pen, fixed system color picker overlay popups during service registration, and removed the unsupported writing vibration toggle (by @Arminosi in #254)
- **Universal Graphics Tablet Support**: Added external drawing tablet support with automatic or manual 0° / 90° / 180° / 270° orientation rotation, workspace mapping, physical aspect ratio preservation, onboard shortcut keys, USB Direct capture without Root, and Android 15+ hover touch blocking bypass
- **Extended Generic Stylus Support**: Added mapping for third and tail buttons, barrel double-tap, long-press actions, haptic feedback, physical eraser end support, and live battery and capability detection
- **Full Quick Action Catalog & Custom Icons**: Browse, search, and bind the complete catalog of tools, actions, and blend modes inside Quick Actions with customizable button icons and independent panel size scaling for Quick Actions and Quick Brush
- **Animation Composition Guides, Timer & Storyboard PDF**: Added animation composition guides (Rule of Thirds, center lines, golden ratio, diagonals, safe frame, and horizon), a frosted Morandi drawing countdown timer, storyboard shot deletion, and A4 portrait/landscape storyboard PDF export (by @Hidden-Jade in #241)

### Bug Fixes
- **Slider Panel Color Accuracy**: Fixed color drift on the circular brush color swatch in docked and floating slider panels so displayed colors match the Color Picker and canvas eyedropper
- **Portrait Narrow Screen Panel Fit**: Constrained toolbars, popups, and dialogs on compact portrait phones so panels stay cleanly inside screen bounds
- **HSV / HSL Translucent Edge Fix**: Fixed translucent pixels turning gray when adjusting colors with HSV / HSL filters
- **Samsung Tab S6 Lite Canvas Crash Fix**: Fixed a crash when opening the canvas on Samsung Galaxy Tab S6 Lite running Android 13

### Improvements
- **Luminous Glass Borders & Panel Polish**: Added subtle luminous glass borders across painting panels and popups, streamlined quick-panel configuration layouts, and improved switch visibility
- **Collab Relay Info & Memory Efficiency**: Displayed community relay contributors in collaborative room status and reduced memory usage during thumbnail updates and long collaborative sessions
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for graphics tablets, generic styli, quick actions, animation guides, countdown timer, and storyboard PDF export

## [v1.11.3] - 2026-11-28

> **Community**: Join our official Discord server to share artworks, give feedback, and connect with other artists: https://discord.gg/METJeXY92t

### Features
- **Unified Full Color Picker**: Editing gradient stops and picking colors across layers, text, comic panels, onion skin, 3D shading sphere, and theme settings now opens the full 5-tab color picker with wheel, square, harmony, palettes, numeric sliders, and editable Hex codes
- **Gallery Sorting & Card Size Controls**: Added persistent artwork sorting (Recently Modified, Name, Most Strokes), three gallery card size options, a details visibility toggle, and a full-width search bar

### Bug Fixes
- **Segmented Control Scroll Guard**: Prevented accidental tab switches when scrolling vertically past segmented selectors
- **Crisp Zoom Default**: Turned off magnification interpolation by default so zoomed-in pixels stay sharp out of the box

### Improvements
- **Gallery Visuals & Motion Polish**: Upgraded the gallery with a floating frosted-glass header, improved bottom bar translucency, theme-adaptive artwork frames, and smoother drag-and-stack animations
- **Press Glow & Toolbar Feedback**: Refined touch-press glow softness, light and dark theme adaptation, and behind-icon highlight feedback across toolbars and controls
- **Collab Dialogs & Edge Feathering**: Streamlined collaborative room dialogs with cleaner single-line inputs and added soft top and bottom scroll feathering to settings pages and dialogs
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for the new gallery sorting and card display options

## [v1.11.2] - 2026-11-27

### Features
- **Custom Toolbar Icons**: Customize tool button icons using text, emojis, built-in icons, or gallery images with optional monochrome theme tinting
- **Collab Room Save Permissions & Live Settings**: Lock rooms to allow saving only each participant's own, shared, and background layers upon exit while blocking in-room full-canvas saves and exports (including for the host), and let hosts update visibility, title, password, approval, and capacity in real time
- **Host Collab from Existing Canvas**: Start a collaborative room directly from any saved gallery artwork via the room creation dialog or artwork menu
- **Collab Quick Interactions & Navigation**: Added quick chat phrases, canvas pin markers, one-tap jump to member cursors, and confirmation prompts before destructive room actions
- **Transform Nudge Acceleration & Snapping**: Hold directional nudge keys for smooth acceleration, and toggle magnetic, grid, or constrained angle snapping during transforms
- **Dynamic Color & Bilingual Changelog**: Enabled Material You dynamic color theming by default on Android 12+, added an in-app changelog viewer following your current language, and unified English fallback localization

### Bug Fixes
- **Collab Relay Auto-Fallback & Reconnect Recovery**: Automatically switches to relay mode when direct connections stall, adds a manual relay switch and non-blocking canvas sync banner, and preserves participant identity after drops or background switches for one-tap reconnection
- **Drawing Guides Corner Fix & Grid Transform**: Fixed accidental corner kinks when starting strokes near drawing guides, and added position and angle adjustments for 2D and isometric grids
- **Safe Gallery Rename & Small-Canvas Recording**: Prevented gallery renames from silently overwriting existing artworks with the same name, and eliminated brief recording hitches when drawing on small canvases

### Improvements
- **Collab Dialogs & Brush Panel Polish**: Unified collaborative painting dialog layouts, added the "Own Layers Only" scope indicator, and refined the Brush Panel header buttons and list layout
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for custom toolbar icons, changelog, transform snapping, drawing guides, and collaborative painting updates

## [v1.11.1] - 2026-11-26

> **Warning**: Due to a major upgrade to the multi-user collab transport architecture, this release is incompatible with v1.11.0, all participants should update to v1.11.1 before joining the same room

### Features
- **Runtime Memory Monitor & Manual Cleanup**: Added a real-time memory card under Canvas Info in settings to inspect app and canvas memory usage, free reclaimable caches in one tap, and clear history with confirmation
- **Collab Transport Upgrade & Network Acceleration**: Upgraded the multi-user collab networking layer with dedicated relay support and an acceleration toggle to improve direct connection rates and sync stability

### Bug Fixes
- **Alpha Mask Stamp & Merge Fix**: Fixed black-and-white mask overlays when stamping visible layers, merging groups, picking colors, flood filling, magic wand selection, magnetic lasso selection, or exporting layers with transparency masks or stroke effects
- **Ink Brush Rotation & Nested Group Transform Fix**: Fixed fragmented strokes on rotated canvases when using the ink brush and fixed offset previews, artifacts, or undo mismatches when transforming nested layer groups
- **Find Edges Filter & Filter Layer Rasterization**: Fixed rendering glitches when choosing transparent line art mode in Find Edges, and changed filter layer rasterization to apply effects layer-by-layer to underlying layers
- **Brush Studio & Image Import Fixes**: Fixed color jitter behavior, test pad clearing residue, and studio brush import failures while unifying tip softness behavior; also fixed high-resolution image imports and cancel responsiveness
- **Collab Sync & Host Reconnect Fix**: Fixed undo mismatches, eraser/brush sync drift, stalled host handoff, and reconnect identity conflicts during collaborative sessions, with automatic room lease renewal and a host reclaim window
- **Inverse Selection Crash Guard**: Fixed a potential crash in selection preview when inverting selections on older Android versions

### Improvements
- **Runtime Memory Scheduling**: Tuned canvas cache budgets per device RAM tier and tightened automatic cache reclamation when switching projects, finishing filters, or moving to the background
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for runtime memory management, multi-user collab, and Brush Studio strings

## [v1.11.0] - 2026-11-26

### Features
- **Multi-User Collab & Online Room Lobby (Beta)**: Join the same canvas in real time via a 6-character room code or public room list, with exclusive/public/locked layer permissions, join approval, password protection, host reconnect takeover, and collab project markers (by @LanRhyme in #236)

### Bug Fixes
- **High Refresh Rate Latency & Front-Buffer Resume**: Fixed canvas overlay deoptimization causing input lag on high-refresh tablets, plus missing predicted ink or extra redraws when resuming from background or falling back to software rendering
- **High-Density Imported Brush Stutter Mitigation**: Added safe spacing floors for tight non-scattered tip presets and dual brushes to reduce stutter during continuous heavy strokes

### Improvements
- **Latency & Stylus Diagnostics Report**: Added per-brand stylus detection summary, display refresh rate, scheduling/front-buffer status, and recent stroke latency telemetry to diagnostics logs
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for multi-user collab and the online room lobby

## [v1.10.3] - 2026-11-25

### Features
- **Brush Studio Redesign**: Reorganized Brush Studio categories to match the overall visual style and added a full blend-mode search panel, Wash/Build-Up paint modes, and an independent eraser switch
- **Color Dynamics & Stroke Noise**: Added hue, saturation, and brightness dynamics curves along with stroke noise controls
- **Speed-Simulated Pressure & Named Undo Toasts**: Added stroke-speed-based width simulation (configurable for finger/non-pressure styli only) and descriptive action names on undo/redo toasts
- **Color Picker Comparison Bubble**: Displays a split comparison bubble of the previous and selected colors while dragging on the wheel or square picker

### Bug Fixes
- **Textured Brush Degradation Fix**: Fixed texture-tip presets occasionally falling back to plain round tips after lazy loading with broken reset behavior
- **Tablet Canvas & Multithreading Stability**: Fixed occasional crashes on Android 12 and 13 tablets when entering or switching canvases and hardened multi-core brush rendering and transform math guards

### Improvements
- **Liquify Smoothness & Parameter Persistence**: Improved real-time liquify fluidity, kept cursor outline sizing consistent, and remembered the last used liquify settings
- **Extended Localization Completion**: Completed Traditional Chinese, Japanese, and Cat language translations for new Brush Studio, blend mode, and settings strings

## [v1.10.2] - 2026-11-23

### Features
- **Quick Layers Drag Reorder**: Long-press and drag layers to reorder them directly inside the Quick Layers panel
- **Layer Swipe-to-Clear & Back Navigation**: Improved left-swipe clearing and property detail back navigation in both Layers and Quick Layers panels
- **Cross-Version Changelog Aggregation**: Update dialog aggregates all release notes between your installed version and the latest release
- **Canvas Open Wave Effect**: Added an organic wave transition toggle in theme settings with layered lighting transitions
- **Fluid Spring Interactions**: Unified spring physics and haptic feedback across segmented controls, switches, and sliders

### Bug Fixes
- **PSD Layer Mask Import**: Fixed missing PSD layer masks by automatically converting them into transparency masks on import
- **Brush & Canvas Stability**: Fixed crashes triggered by bristle brushes, texture options, canvas switching, and resource loading

### Improvements
- **Layer List Visual Polish**: Refined selected layer backgrounds, drag-floating cards, and insertion indicator lines

## [v1.10.1] - 2026-11-22

### Features
- **Transform Box Lightweight Visuals**: Kept only the four corner badges with direct edge-line scaling and switched handles/outlines to translucent light gray to reduce visual obstruction
- **5-Point Fisheye Perspective Guide & Snapping**: Added 5-point fisheye spherical grids and center rays with curve snapping and grouped them under Perspective guides
- **Split HSV & HSL Adjustments**: Separated the legacy HSBC filter into dedicated HSV and HSL adjustment filters with smoother additive HSL lightness
- **Independent Reference Window Pages**: Image and canvas tabs in the Reference window maintain independent zoom and pan transforms
- **Selection Copy-Only & Storyboard Improvements**: Added copy-only/paste actions to selection menu, preserved timeline toggle access, and added SRT storyboard frame & multi-audio track support (by @Hidden-Jade in #188)

### Bug Fixes
- **Timelapse Missing Frames & Black Background**: Used bilinear downsampling with relaxed frame-change thresholds, removed duplicate throttling, and fixed black backgrounds when exporting transparent MP4s
- **Save Failure Diagnostics & Low-Memory Protection**: Validated zip and PNG outputs with structured stage/errno error reporting, persistent failure logs, pre-save cache trimming, low-memory alerts, and empty-layer snapshot guards
- **Transparency Mask & KRA Compatibility**: Fixed transparency masks sticking to unrelated groups or tearing on drag, and added full Krita native `pixelselection` mask import/export
- **Comic Panel & Animation Cel Fixes**: Fixed panel mask/border metadata syncing, top-level border re-stroking on export, new animation frame cel occupancy, and single-cel clearing

### Improvements
- **Timelapse Frame Capture Reuse**: Reused a single capture bitmap per stroke to eliminate repeated 1080p allocations
- **Cold-Start Preset Fast Check & Log Throttling**: Checked preset `mtime + size` to skip redundant disk writes on startup and filtered noisy logs

## [v1.10.0] - 2026-11-21

### Features
- **Multi-Block Vector Text Layers**: Maintain multiple text blocks per layer with inline live editing, horizontal/vertical layouts, boundary auto-wrap, and full project persistence
- **QuickShape Symmetry & 3D Perspective Integration**: Enabled QuickShape recognition alongside Symmetry and 3D Perspective guides with real-time mirrored previews (by @MatikaneMeika in #205)
- **Shortcut Gestures & Three-Finger Brush Swipe**: Added double-tap and tap-drag gesture bindings for canvas flip, reset rotation, eraser toggle, plus three-finger horizontal/vertical swipes for brush size and opacity
- **Free Canvas Adjust Gestures**: Pinch, drag, and rotate freely while using the canvas crop/adjust tool with continuous live feedback
- **Motion & Lighting Polish**: Added gallery-to-canvas wave transitions, staggered panel entrances, selection glow bursts, eyedropper spectrum glow, and shimmer toasts

### Bug Fixes
- **Timelapse & Mask Capture Fixes**: Fixed white-block artifacts from transparency mask frame capture and updated export video dimensions after resizing the canvas
- **Shading Assist OOM & Lifecycle Guards**: Added downsampling safeguards on huge canvases and fixed bitmap lifecycle crashes
- **Transform Undo Drift & Per-Gesture Undo**: Fixed async guard timing and added per-gesture undo within a transform session (by @MatikaneMeika in #204)
- **Drawing Guide Handle Convergence**: Tightened Symmetry and Perspective handle hit radii and split Symmetry Center X/Y sliders (by @MatikaneMeika in #203)
- **Compose Lint Fixes**: Resolved direct `Context` resource lookups inside `CanvasAdjustOverlay`

### Improvements
- **Selection Viewport Clipping & Optimization**: Inverse-viewport clipped selection overlays and marching ants to eliminate lag when zooming deep into selections
- **Drawing Assist Panel Redesign**: Rebuilt Drawing Assist into Spatial Guides and QuickShape tabs with one-tap highlight disable pills (by @MatikaneMeika in #202)
- **Dual-Island Bottom Navigation**: Reworked the home bottom bar into a dual-island capsule dock with frosted glass and haptic slot snapping

---

> Older releases (`v1.9.3` and earlier) are archived in Chinese in [CHANGELOG_ZH.md](CHANGELOG_ZH.md)
