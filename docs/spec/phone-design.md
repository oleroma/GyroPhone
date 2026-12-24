# Phone: design

How the app's own pages look: the capsules, settings, dialogs, Connection and Stats. The pad's controls and the gyro displays have their own drawing and take only the colours from here; the mapping editor's cards and chips are in `ui/EditorCard.kt`. Icons are the thin lines of `ui/GpIcons.kt`, never emoji or font symbols. The look is that of an instrument: dark glass, thin lines, one accent. Nothing in it moves by itself.

## Tokens (`ui/GpTheme.kt`)

| Token | Value | Used for |
|---|---|---|
| `GpColor.bg`, `surface1`, `surface2`, `surface3` | `#080B10`, `#0F151B`, `#151D25`, `#1E2832` | the page; the base of `accentFill`; menus; pressed or dragged |
| `glass` | `#070B11` | the dark of all [glass](#glass-uigpglasskt) |
| `text`, `textDim`, `textOff` | `#E2E8ED`, `#9AA9B6`, `#7F8E9B` | names and values; hints and choices not picked; disabled |
| `hairline`, `edge` | `#25313C`, `#576A7A` | panel edges and dividers; the edge of what can be pressed |
| `accent`, `accentFill`, `accentText` | `#63C7DC` until another is picked; the other two are worked out from it | what is picked, on or set here; its fill; text on that fill |
| `warn`, `error` | `#E5B455`, `#F0808A` | warnings only; errors and deleting only |
| `GpShape` | two opposite corners cut: chips and fields 5 dp, buttons and capsules 7 dp, dialogs 12 dp; menus 2 dp round | a glass panel cuts its own corners, 10 dp |
| `GpDim` | gaps 4 / 8 / 12 dp, lines 1 dp, smallest touch target 44 dp, pages at most 760 dp wide | |
| `GP_MOTION_MS` | 120 ms | sections, tabs, chips, switches; a tap never waits for it |

Text is the system sans; section names and tags are small spaced capitals (`GpText.tag`), values monospace (`GpText.value`). Text colours keep at least 4.5:1 on the page, panels and dialogs. `GpTheme` also hands these to Material's roles, so Material parts match.

**The accent can be picked**: the [workspace](phone-workspaces.md)'s Colour, else the Defaults', else App › Colour. `GpColor.setAccent` is the one place it is set, and everything that reads `GpColor.accent` while composing or drawing follows at once. `accentTones` works out the three tones: a colour too dark to read on GP's surfaces is made lighter, first within its own hue and only then toward white; `accentText` is it 60 % toward white, and `accentFill` is `surface1` 20 % toward it. So take these three, never a fixed accent colour.

## Glass (`ui/GpGlass.kt`)

One material for everything on a page. Its brushes are made once per size and colour.

| Part | What it draws | Use it for |
|---|---|---|
| `restGlass` | nearly black, a little of the accent toward the top | the brush of glass at rest, in a drawing of your own (a controller, a key) |
| `litGlass` | the accent pours in from the top; from top to bottom only on something more than twice as wide as high | the brush of glass that is picked, on or pressed, in a drawing of your own |
| `gpGlass` | either of them in a shape, with an edge that goes out toward the bottom; lit, a bright line stands just off its top (`arc`) | anything to tap: buttons, chips, segments, capsules, tiles, the search field |
| `gpPanelGlass` | a panel with two corners cut and light along its top edge; `solid` lets nothing through | groups of settings (`gpPanel`), the mapping editor's library; solid for what floats over a page, as dialogs do |
| `gpBar` | a sheen of the accent and a line under it | the bar along the top of the mapping editor |
| `gpPage` | the page's dark, light from the top right and the rings of a large dial there | behind a whole page, once |

A button's glass is 36 dp high in the 48 dp box a finger gets (`gpGlass`'s `touchBox`); one that is taller, with two lines of text, fills its box.

## Parts (`ui/GpComponents.kt`)

- **Panel** (`gpPanel`): glass above the page. **Heading** (`GpHeading`): a tick, the name in capitals, a hairline to the end.
- **Buttons**: `Button` (lit glass; the next thing to do), `OutlinedButton` (a page's other actions) and `FilledTonalButton` (an editor's Done), both glass at rest, `TextButton` (text alone; the quietest).
- **Choices**: `FilterChip` for a few options, `GpSegments` for a full-width either/or, `GpTab` for tabs (underlined, light rising from the line), `Switch`. What is picked is lit glass. A row of tabs or layers that goes on past the edge fades there.
- **Slider** (`ui/CompactSlider.kt`): a thin track over tick marks at each tenth, an upright handle, the value at the right of its name.
- **Dialogs** (`ui/AppDialogs.kt`): `AlertDialog` and `Dialog`.

These have the names of Material's parts, and a file in `ui/` gets them by **not importing Material's**: an `import androidx.compose.material3.Button` (or `FilterChip`, `Switch`, `Slider`, `AlertDialog`…) brings the stock look back.

## Drawings beside feel settings

A setting about a feel has a small drawing by its slider (`ui/FeelDrawings.kt`), redrawn only when the value changes: Tap time as a time line (tap and double tap gap, then long press), a finger position's Deadzones and Snap as its value along the travel, a custom haptic as a burst, a gyro display's colours as a sketch. The swipe pies and the acceleration graph are drawn too, and can be touched.

Edit mode's menu, its lists and the pad's short notes (workspace, layer) use `ui/EditMenuParts.kt`: cut corners, the accent for what is on, amber for the selected control's buttons, teal for Sync.
