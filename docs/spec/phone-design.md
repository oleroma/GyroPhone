# Phone: design

How the app's own pages look: the capsules, settings, dialogs, Connection and Stats. The pad's controls and the gyro displays have their own drawing and take only the colours from here; the mapping editor's cards and chips are in `ui/EditorCard.kt`. Icons are the thin lines of `ui/GpIcons.kt`, never emoji or font symbols. The look is that of an instrument: dark and flat, thin lines instead of filled cards, one accent.

## Tokens (`ui/GpTheme.kt`)

| Token | Value | Used for |
|---|---|---|
| `GpColor.bg`, `surface1`, `surface2`, `surface3` | `#0A0E13`, `#0F151B`, `#151D25`, `#1E2832` | the page; panels; dialogs, menus; pressed or dragged |
| `text`, `textDim`, `textOff` | `#E2E8ED`, `#9AA9B6`, `#7F8E9B` | names and values; hints and choices not picked; disabled |
| `hairline`, `edge` | `#25313C`, `#576A7A` | panel edges and dividers; the edge of what can be pressed |
| `accent`, `accentFill`, `accentText` | `#63C7DC`, `#12303A`, `#BDEAF4` | what is picked, on or set here (GP's own; each [workspace](phone-workspaces.md) may have its own colour, else App › Colour); its fill; text on that fill |
| `warn`, `error` | `#E5B455`, `#F0808A` | warnings only; errors and deleting only |
| `GpShape` | chips, fields and panels 2 dp round; buttons and capsules two opposite corners cut 6 dp; dialogs 12 dp | |
| `GpDim` | gaps 4 / 8 / 12 dp, lines 1 dp, smallest touch target 44 dp, pages at most 760 dp wide | |
| `GP_MOTION_MS` | 120 ms | sections, tabs, chips, switches; a tap never waits for it |

Text is the system sans; section names and tags are small spaced capitals (`GpText.tag`), values monospace (`GpText.value`). Text colours keep at least 4.5:1 on the page, panels and dialogs. `GpTheme` also hands these to Material's roles, so Material parts match.

## Parts (`ui/GpComponents.kt`)

- **Panel** (`gpPanel`): a hairline frame with a small bracket at each corner. **Heading** (`GpHeading`): a tick, the name in capitals, a hairline to the end.
- **Buttons**: `Button` (accent; the next thing to do), `OutlinedButton` (a page's other actions), `FilledTonalButton` (an editor's Done), `TextButton` (the quietest).
- **Choices**: `FilterChip` for a few options, `GpSegments` for a full-width either/or, `GpTab` for tabs (underlined), `Switch`. A row of tabs or layers that goes on past the edge fades there.
- **Slider** (`ui/CompactSlider.kt`): a thin track over tick marks at each tenth, an upright handle, the value at the right of its name.
- **Dialogs** (`ui/AppDialogs.kt`): `AlertDialog` and `Dialog`.

These have the names of Material's parts, and a file in `ui/` gets them by **not importing Material's**: an `import androidx.compose.material3.Button` (or `FilterChip`, `Switch`, `Slider`, `AlertDialog`…) brings the stock look back.

## Drawings beside feel settings

A setting about a feel has a small drawing by its slider (`ui/FeelDrawings.kt`), redrawn only when the value changes: Tap time as a time line (tap and double tap gap, then long press), a finger position's Deadzones and Snap as its value along the travel, a custom haptic as a burst, a gyro display's colours as a sketch. The swipe pies and the acceleration graph are drawn too, and can be touched.

Edit mode's menu, its lists and the pad's short notes (workspace, layer) use `ui/EditMenuParts.kt`: cut corners, the accent for what is on, amber for the selected control's buttons, teal for Sync.
