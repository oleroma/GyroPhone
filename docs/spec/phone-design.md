# Phone: design

How the app's own pages look: the capsules, settings, dialogs, Connection and Stats. The pad's controls and the gyro displays have their own drawing and take only the colours from here; the mapping editor's cards and chips are in `ui/EditorCard.kt`. Icons are the thin lines of `ui/GpIcons.kt`, never emoji or font symbols. The look is calm and made for use: quiet dark panes told apart by their shade, even round corners, one softened accent. Nothing in it moves by itself.

**Rule of thumb**: a line or a colour is there only where it tells something. So no cut corners, corner brackets, marks before headings or spaced capitals, and an edge or the accent only on what is picked, on, pressed or can take what is dragged. Names, tags and titles are in sentence case.

## Tokens (`ui/GpTheme.kt`)

| Token | Value | Used for |
|---|---|---|
| `GpColor.bg`, `surface1`, `surface2`, `surface3` | `#0D0F12`, `#14181C`, `#1B2025`, `#262C32` | the page; panels and the base of `accentFill`; what is raised (menus, dialogs); pressed, dragged, mapped chips, the off part of a track |
| `glass` | `#121519` | the dark of a small hub (`hub`) |
| `text`, `textDim`, `textOff` | `#DDE1E5`, `#9CA5AD`, `#838C94` | names and values; hints and choices not picked; disabled |
| `hairline`, `edge` | `#23282D`, `#4A5259` | panel edges and dividers; the few edges and quiet icons that need to stand out more |
| `accent`, `accentFill`, `accentText` | `#63C7DC` until another is picked, softened; the other two are worked out from it | what is picked, on or set here; its fill; text on that fill |
| `warn`, `error` | `#E5B455`, `#F0808A` | warnings only; errors and deleting only |
| `GpShape` | all four corners round alike: `chip` 8 dp, `button` 10 dp, `panel` 14 dp, `dialog` 20 dp | chips and fields; buttons and capsules; panels, cards and menus; dialogs |
| `GpDim` | gaps 4 / 8 / 12 dp, lines 1 dp, smallest touch target 44 dp, pages at most 760 dp wide | |
| `GP_MOTION_MS` | 120 ms | sections, tabs, chips, switches; a tap never waits for it |

Text is the system sans; section names and tags are small and quiet (`GpText.tag`), values monospace (`GpText.value`). Text colours keep at least 4.5:1 on the page, panels and dialogs. `GpTheme` also hands these to Material's roles, so Material parts match.

**The accent can be picked**: the [workspace](phone-workspaces.md)'s Colour, else the Defaults', else App › Colour. `GpColor.setAccent` is the one place it is set, and everything that reads `GpColor.accent` while composing or drawing follows at once. `accentTones` works out the three tones: a colour too dark to read on GP's surfaces is made lighter, first within its own hue and only then toward white; it then takes 16 % of its own grey, which takes the glare off a pure colour on a dark screen (`SOFTEN`). `accentText` is that 68 % toward white, and `accentFill` is `surface1` 18 % toward it. So take these three, never a fixed accent colour.

## Panes (`ui/GpGlass.kt`)

Everything on a page stands on one of these. Their brushes are made once per size and colour.

| Part | What it draws | Use it for |
|---|---|---|
| `restGlass` | neutral, a shade lighter than the page and a touch more so at its top; `strength` over 1 adds a little accent | the brush of something at rest, in a drawing of your own (a controller, a key) |
| `litGlass` | the accent mixed well into the dark, a little stronger at the top | the brush of something picked, on or pressed, in a drawing of your own |
| `gpGlass` | either of them in a shape; only what is lit has an edge, a thin one in the accent | anything to tap: buttons, chips, segments, capsules, tiles, the search field |
| `gpPanelGlass` | one flat surface with round corners (14 dp) and a hairline just lighter than it; `solid` is a step lighter | groups of settings (`gpPanel`), the mapping editor's library; solid for what floats over a page, as dialogs do (20 dp) |
| `gpBar` | `surface1` with a hairline under it | the bar along the top of the mapping editor |
| `gpPage` | the page's dark, a breath lighter at the top with the least of the accent in it | behind a whole page, once |

A button's pane is 36 dp high in the 48 dp box a finger gets (`gpGlass`'s `touchBox`); one that is taller, with two lines of text, fills its box.

## Parts (`ui/GpComponents.kt`)

- **Panel** (`gpPanel`): a surface a shade lighter than the page. **Heading** (`GpHeading`): its name, small, in the accent.
- **Buttons**: `Button` (a lit pane; the next thing to do), `OutlinedButton` (a page's other actions) and `FilledTonalButton` (an editor's Done), both panes at rest, `TextButton` (text alone; the quietest).
- **Choices**: `FilterChip` for a few options, `GpSegments` for a full-width either/or, `GpTab` for tabs (a short line under the picked one), `Switch`. What is picked stands on a lit pane. A row of tabs or layers that goes on past the edge fades there.
- **Slider** (`ui/CompactSlider.kt`): a round 4 dp track, filled up to a round light handle, the value at the right of its name.
- **Dialogs** (`ui/AppDialogs.kt`): `AlertDialog` and `Dialog`.

These have the names of Material's parts, and a file in `ui/` gets them by **not importing Material's**: an `import androidx.compose.material3.Button` (or `FilterChip`, `Switch`, `Slider`, `AlertDialog`…) brings the stock look back.

## Drawings beside feel settings

A setting about a feel has a small drawing by its slider (`ui/FeelDrawings.kt`), redrawn only when the value changes: Tap time as a time line (tap and double tap gap, then long press), a finger position's Deadzones and Snap as its value along the travel, a custom haptic as a burst, a gyro display's colours as a sketch. The swipe pies and the acceleration graph are drawn too, and can be touched.

Edit mode's menu, its lists and the pad's short notes (workspace, layer) use `ui/EditMenuParts.kt`: dark panels with round corners, the accent for what is on, amber for the selected control's buttons, teal for Sync.
