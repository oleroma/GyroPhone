# Phone: settings

Where every setting lives and its default. How the pages look is in [Design](phone-design.md). How workspace settings inherit is in [Workspaces](phone-workspaces.md).

## How settings pages work

**Sliders** (`ui/CompactSlider.kt`): dragging moves the handle from where it is (it does not jump to the finger). **A tap on a slider without dragging opens a box to type the exact value**, which may go past the slider's ends (a gyro sensitivity up to the highest the app takes, above the Slider cap). A slider with two handles (deadzones, ranges) types the handle nearest the tap; its handles may pass each other.

Every settings page (`ui/SettingsLayout.kt`) has a low **search** field on top (in landscape beside the first row of tabs, to leave more room for the settings; it takes the whole row while it holds text) and its **categories as tabs**, each named by what it controls (Gyro, Touchpad, Tilt & shake, Buttons, Taps, Haptics; a category with several parts has headed groups inside) (underlined when picked, scrolling sideways when they don't fit, the picked one always scrolled into sight); both scroll away with the settings, so only the page's title row (and the fixed actions beside or under it) stays put. Tapping a tab shows that one category, always open. **Long press a tab and drag it sideways** to move it. The order and the last picked tab are remembered per kind of page. Where a page has tabs of its own (a workspace's Base and layers, as chips after a "Layers" label so they don't read as category tabs), those sit above the category tabs. The search filters every setting by its words (every word must match): while it holds text the tabs hide and every category with a match shows as a card, open, under its name; a long press on a card's name drags it up or down there. Values a level sets itself are highlighted (an accent bar at the left, a faint tint, the value in the accent) with **↺** to follow the parent again.

## App and Defaults (the pad's App and Defaults capsules)

`ui/AppSettings.kt`: two pages, each from its own capsule on the pad's top row: **App** (a gear) and **Defaults** (sliders).

### App page (app-wide, not inherited)

| Category | Setting | Default |
|---|---|---|
| Screen | Start in fullscreen | off |
| | Double Back to leave fullscreen (mistouch guard: in fullscreen one Back does nothing, two within the time bring the top row back); Double Back time 250 / 300 / 400 / 500 / 700 ms / 1 s | off; 400 ms |
| | Keep the screen on while the pad is open | on |
| | Black screen when idle; Black screen after 30 s / 1 / 2 / 5 min | off; 1 min |
| | Screen rotation: Auto, Landscape, Portrait, Forced portrait, Forced landscape (top left / top right) | Auto |
| | Send input only while the pad is open; under it Hardware devices too (controllers, keyboards, volume buttons) | on; off |
| Colour | Accent colour: 12 ready ones or any other. A workspace's or the Defaults' own Colour goes before it; the page says whose shows then | Ice (`#63C7DC`) |
| Workspace switching | Wrap around (Next workspace on the last one goes to the first) | off |
| Touch display | Show touches, Trail behind fingers (length, fade), Fade out after lift, Show mappings on buttons, swipe line, Move rulers, sliders on buttons (and their colour) | see [Pad UI](phone-pad-ui.md) |
| Gyro | Jitter cutoff (0–5 °/s), Smoothing below (0–10 °/s); **Slider cap**: the top of every gyro sensitivity slider and Gyro sensitivity range, in RWS for workspaces that know their game (1–50) and in counts per degree for the others (4–250) | both off; 10 RWS, 64 counts/° |
| Gyro display | Parallax edge (Turn / Tilt); **Fade when phone rests**: the gyro displays on the pad (the kinds with a Level) fade while the phone lies within Flat within (10°) of the tilt each was last leveled at, turning slower than Still below (0.5 °/s, live speed shown), with no finger, key or controller stick in use, for Quiet for (3 s); they fade to Fade to (30 %) over Fade over (0.5 s) and come back at once. Same rules as the PC's overlays ([PC overlays](pc-overlays.md)); never in edit mode (`RestDetector`, `TouchVisuals.restFade`, `GyroDisplay.levelUp`) | parallax off; fade on |
| Controllers | The attached game pads | |
| Vibration | **Vibrate with game rumble**: the game's rumble on the PC's virtual controller (Xbox 360 or DualShock 4 output) vibrates the phone, as strong as the stronger motor, while a PC is connected; a haptic mapping's hold or tick plays over it (`PhoneHaptics.rumble`). The protocol's notice buzz (RUMBLE pattern BUZZ, `PhoneHaptics.buzz`) would play either way, but nothing on the PC sends it any more: the timed Performance test record that used it is gone. The switch's hint on the phone still mentions it | on |
| Performance | **Read USB controllers directly** ([Controllers](phone-controllers.md), on); **Diagnostics** (every log at once, on both sides; see [Pad UI](phone-pad-ui.md#diagnostics)), **Keep** 1–30 min, **Save** while on | Diagnostics off: nothing is measured or logged; Keep 3 min. While on the pad shows a red dot ([Pad UI](phone-pad-ui.md)); the phone also keeps a per-packet flight record (saved as `phone-<time>-flight.bin` beside the text save) and sends its setup (battery, charging, temperature, Wi-Fi, USB adapter) to the PC each second, and logs its Wi-Fi each second plus every Wi-Fi scan it hears of ([Pad UI](phone-pad-ui.md#diagnostics)) ([PC companion](pc-companion.md#diagnostics)) |
| Backup | **Export everything**, **Import everything…** (asks first; see [Workspaces](phone-workspaces.md)); **Automatic backups**: the newest copies the app took by itself (on an update, before an import or restore, and every 10 minutes after a save), each with its time, why it was taken and **Restore** (asks first; see [Workspaces](phone-workspaces.md#storage)) | — |
| About | Version, gyro source and measured rate | — |

### Defaults page

The Defaults' workspace settings (the same categories as a workspace's, below), each highlighted with ↺ where it differs from the built-in value, plus **Mappings**: the touchpad and motion mappings every workspace starts from (none until mapped; Presets has Windows touchpad and Gyro mouse).

**Children that set their own value.** Under each setting that some child sets itself, a small quiet line lists them: how many, then each one's name and value, for example "2 own: Apex 2.6 · Desk › Aim ×0.5". Only the **nearest** show: a workspace that sets it stands for its layers and buttons (its own settings list them), and only under a workspace that follows do its layers ("Workspace › Layer") and touch buttons ("Workspace › Button", or "Workspace › Layer › Button" for a button's gyro in a layer) show. A level that follows its parent shows no line for that setting. A workspace's slider overrides (a Toggle sensitivity slider's kept value, [Mapping system](phone-mapping.md#set-value-and-move-sliders)) show as "Aim slider 4.7" in its list. A value that is a factor of the parent's shows as ×; one with no short form (an acceleration curve, a haptic feel) shows the name only. The first 3 show; **+N more ▾** (tap the line) lists the rest in place, **▴ less** folds them again. **Reset children** (asks first) makes the whole branch below follow this setting again, not only the ones listed. Settings no child sets have no line. The workspace settings show the same line for the workspace's layers and buttons (a button's value in a layer only where that layer follows), and a layer's for the buttons (a button's own value wins over every layer). The ⚙ of a gyro axis, tilt, shake, Move X / Y or swipe direction in the mapping editor shows it too. Physical controller buttons' held gyro (device presets) is not counted. (`core/model/OverridingChildren.kt`, `ui/OverrideSettings.kt` `ChildLine`)

## Workspace settings

Opened by the sliders icon in edit mode's menu or the touchpad's Settings in its mapping editor (`ui/PadMenu.kt` `WorkspaceSettingsPage`, `ui/WorkspaceSettingsList.kt`). **Rename, Duplicate, Delete** (not the last), **Copy mappings from…** and **Export** sit fixed at the top, outside the scrolling list: in the title row in landscape, under the title in portrait (`WorkspaceTopBar`). Chips on top of the list pick **Base** or a layer: a layer's page shows only what a layer may set.

| Category | Contents | Defaults |
|---|---|---|
| Gyro | Gyro to mouse (Ratchet enables / Ratchet disables / Gyro off), Gyro space (Local / World / Player; each gyro card's ⚙ can set its own Space, see [Gyro math](phone-gyro-math.md)), Yaw axis (Screen Z / Screen Y / Screen X, Flipped, Custom after a granular Set orientation, and a Set orientation button that picks the axis pointing up now and levels the displays from it; workspace and Defaults only), Game (preset game + in-game sensitivity, or counts per 360, Measure), Sensitivity (per axis via ⚙: its own value, or following the shared Sensitivity, another axis or a named gyro sensitivity times a Scale), Acceleration curve (Off, Light, Strong, custom; by this axis or the whole phone), Inertia (Smooth / Linear) and Glide, PC pad yaw / pitch / roll (the phone axis each DualShock 4 or DualSense axis follows, or None, and Invert; workspace and Defaults only) | Ratchet enables, Local, Screen Z, no game, 16 counts/°, Off, inertia off, 325 ms, pad yaw = Yaw, pitch = Pitch, roll = Roll |
| | Drift correction (Base only; one setting for the phone): Android or GP (GP only on a phone with an uncalibrated gyro); with GP, Calibrate, Clear and "Re-measure when the phone rests" | Android; re-measure off |
| Touchpad | The workspace touch surface, in groups: Cursor & scrolling (speed, acceleration, inertia, deadzone), Move X & Y, Quick swipes, Held swipes, Length zones (lengths and pies, per direction and per Move) | see [Mapping system](phone-mapping.md) |
| Tilt & shake | Tilt range, Tilt deadzone (per axis), Use compass when flat (sideways tilt lying flat; with a warning that magnets and metal bend it), Shake strength | 30°, off, off, 14 m/s² |
| Buttons (Base only) | Colour (the whole app and pad while the workspace is in use) and Backdrop (soft light behind the controls, shade under sticks and wheels), both in [Workspaces](phone-workspaces.md); Control opacity (10–100 %); the look of the touch controls ([Pad UI](phone-pad-ui.md#looks-shapes-and-backdrop)) | the Defaults' (theirs: App › Colour); on; 100 %; Dial |
| Haptics | Feel (system or custom strength / length), Ticks play (On press / enter, On release / exit, Both) | system, On press |
| Taps | Tap time (100–1000 ms): the longest tap, when a long press starts, and the double-tap gap. A Tap time slider (a mapping, see [Mapping system](phone-mapping.md#set-value-and-move-sliders)) can change it while you play | 300 ms |

## A touch control's or controller button's settings

The mapping editor's ⚙ Settings (`ui/ControlSettingsScreen.kt`, `ui/ActionSettings.kt`): **Shape & size** (shape and its turn, layer, Shares touches, opacity, fade, size; the label is in the mapping editor's title), **Style** (its [look](phone-pad-ui.md#looks-shapes-and-backdrop) over the workspace's), **Layers** (when the workspace has layers), **Press** (the button's How its chips follow; with Toggle also its **Initial state** On / Off and **Also ends on**, see [Mapping](phone-mapping.md#when-how-and-where)), **Gyro** and **Touchpad** (the gyro's sensitivity and acceleration and the touchpad cursor's speed while it is held), **Haptics** (its own Feel and Ticks play over the workspace's, for its haptic chips and Buzz cards), then **Swipes** for a button that swipes (the same groups as the workspace Touchpad, its own over the workspace's) or **Stick** for a stick (deadzone, zones, Outer ring and **Flick stick**, see [Mapping](phone-mapping.md#touch-controls)). A controller button's ⚙ has the same Gyro and Touchpad tabs; a controller stick's tuning has Flick stick at its top ([Controllers](phone-controllers.md#stick-and-trigger-tuning)).

## Connection page

`ui/ConnectScreen.kt`. The top switch picks **Bluetooth** or **Wi-Fi** (Wi-Fi on a fresh install; an install from before that keeps what it had, see [Connection](phone-connection.md)).

| Category | Contents | Default |
|---|---|---|
| PC | Bluetooth: registration, Make discoverable, paired PCs. Wi-Fi: Scan QR code, found and paired PCs, Enter PC address | — |
| Key pairing (Wi-Fi) | This phone's key, share `phone.pub`, import `host.pub`, trusted PCs, Connect automatically | on |
| Link quality (Wi-Fi) | Rates, loss, latency, jitter, radio, USB | — |
| Report rate | Bluetooth 30/45/60/75/90 Hz; Wi-Fi 250/500/1000 Hz | 60 Hz; 1000 Hz |
| Gyro rate | 1 / 2 / 4 kHz | 4 kHz |
| PC controller (Wi-Fi) | Use PC controller for gyro ratchet ([Controllers](phone-controllers.md)) | off |
| Stop when idle | Off / 5 / 10 / 30 min | 10 min |

## Where it is stored

App-wide settings, the gyro bias, capsule order and UI state are Android shared preferences in `GamepadRuntime`. Workspace and Defaults settings are in the workspace set file. Details in [Workspaces](phone-workspaces.md#storage).

## Key files

`ui/AppSettings.kt`, `ui/SettingsLayout.kt`, `ui/CollapsibleSection.kt`, `ui/OverrideSettings.kt`, `ui/WorkspaceSettingsList.kt`, `ui/PadMenu.kt`, `ui/ConnectScreen.kt`, `ui/GameSensSettings.kt`, `ui/AccelCurveSetting.kt`, `ui/HapticFeelEditor.kt`, `ui/GpComponents.kt`, `ui/DirectionSettings.kt`, `runtime/GamepadRuntime.kt`.
