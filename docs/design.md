# Design

Janus was the god of doors: one face looks at the watch, the other at the phone. The
app is the quiet side of that pair. It is opened for a few seconds, often with one
hand, often while walking. Everything here follows from that.

This is the specification: how the app looks, and why. The look it has is the measure for
every change, and a change of it begins here. The tables of tokens are compared with the code by
`DesignTest` in `ui:glass`, both ways, and each control has a picture that is compared as well. How
the material is made is in the [rules of its package](../ui/glass/src/main/kotlin/io/github/troymitchell/janus/glass/material/AGENTS.md).

| Section | Has |
| --- | --- |
| [Principles](#principles) | What every screen is held against |
| [Material](#material-liquid-glass) | The glass, its sizes, its room, its three forms |
| [Color](#color) | Every token, where it may be used, the sky, the contrast |
| [Type](#type) | The scale, figures and units, Chinese beside Latin, large text |
| [Space and shape](#space-and-shape) | Distances, sizes, corners |
| [Motion](#motion) | The springs, every animation, what the hand feels |
| [Controls](#controls) | When to use which, its states, its smallest size, its picture |
| [Symbols](#symbols) | The small icons in the app |
| [Screens](#screens) | What is on each, and where |
| [The icon](#the-icon) | What it means and what may be done with it |
| [Do and do not](#do-and-do-not) | All of it as short answers |

## Principles

1. **One glance, one answer.** Each screen has one thing that is largest. On Today
   it is the steps. Nobody has to search for it.
2. **The thumb decides the layout.** What one *reads* is in the upper half. What
   one *touches* is in the lower half: navigation, the main action, sheets. A target
   is at least 48 dp, the main ones 56.
3. **What is held is glass, what is settled is solid.** The glass layer floats above
   the content and holds navigation and actions. Numbers and charts lie on solid ground,
   and glass never lies on glass. What a control marks as chosen is solid too, and becomes glass
   while a finger holds it. The thumb of a switch or a slider is glass as well while the watch has not
   confirmed yet: what is asked for is not solid.
4. **Honest.** What the watch does not measure is not there. Old values say how old.
   A switch moves when the watch has confirmed.
5. **Calm.** Nothing moves without a cause. Motion starts from the finger, follows
   it, and ends in a spring, not in an effect.
6. **Few words.** A page is for one thing and says it in one sentence. What only some want to know is closed
   at first and opens with a tap. What is as it should be is not mentioned, only what is missing.

## Material: liquid glass

The material behaves like a thick, clear lens lying on the content.

| Property | How it looks | How it is made |
| --- | --- | --- |
| Refraction | Content bends near the rim, as in a drop. The middle stays readable | A shader takes the distance to the rim of the shape and follows a ray through a rounded edge with Snell's law. The profile of the edge leaves the flat middle without a kink |
| Dispersion | A trace of color in the bent zone, seen only when looked for | Red and blue are sampled a little apart |
| Frost | Enough blur that text behind does not compete | Blur before refraction, less for small shapes |
| Veil | The body turns milky where the content would take away the contrast, and only there | Each point is mixed with the veil until its brightness is on the right side of a bound |
| Light | A thin highlight on the rim that turns with the phone, slowly | Rim normal against a light direction from the gravity sensor, in steps of about 4 degrees |
| Depth | A soft shadow, wider for larger glass. It comes and goes with the glass and never shows an edge | What fades does so in a layer with room for its shadow |
| Touch | It swells under the finger, light gathers there, and it follows a drag by 6 dp at most | Scale and an inner glow with a spring |
| Merge | Two pieces that come close flow into one | A smooth minimum of their distances |

### Sizes of glass

A piece of glass takes one of these styles, never numbers of its own. All lengths are in dp. The one
exception is the one drop at the end of a pairing: its edge gets thinner around the sun.

| Style | Frost | Edge | Depth | Dispersion | Zoom | Shadow | Room | Swell | Merge | Veil |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `Bar` | 6 | 22 | 18 | 3 % | 1 | 24 | 48 | 3 | 12 | 42 % |
| `Button` | 5 | 18 | 15 | 3 % | 1 | 16 | 32 | 3 | 12 | 42 % |
| `Sheet` | 28 | 20 | 28 | 3 % | 1 | 36 | 72 | 0 | 12 | 80 % |
| `Lens` | 0 | 16 | 7 | 5 % | 1.14 | 12 | 24 | 0 | 12 | none |
| `Bead` | 0 | 9 | 1 | 8 % | 1 | 9 | 18 | 0 | 12 | none |
| `Drop` | 1.5 | 40 | 22 | 4 % | 1 | 22 | 44 | 5 | 36 | 42 % |
| `Gem` | 0 | 34 | 30 | 6 % | 1 | 22 | 44 | 3 | 30 | none |

- *Edge* is the width of the zone that bends, *depth* the thickness below it: how far it bends.
  *Dispersion* is how far red and blue part, as a share of the bend. *Zoom* is how much larger the middle
  shows what is below.
- *Room* is how far around the glass its shadow can be seen, twice the shadow. A layer that fades the
  glass needs that much on every side, or the shadow ends in a dark box. The thumb at rest has a small
  shadow of its own and needs 8.
- *Swell* is how much it grows on each side under a finger. Pieces closer than half of *merge* flow
  into one.
- *Veil* is how much of the veil lies over everything, also where text could do without. Glass
  without a veil carries no text.

| Style | Is for |
| --- | --- |
| `Bar` | The navigation bar and the drop beside it |
| `Button` | Buttons and the capsule, by themselves |
| `Sheet` | What comes up from below over the whole width, with text on it |
| `Lens` | What a finger holds in the bar and in segments |
| `Bead` | The thumb of a switch and of a slider: what passes under it stays a straight line |
| `Drop` | The watches found nearby, and the phone that rings: all edge, hardly any middle |
| `Gem` | The phone and the watch of the first steps, with nothing to read on them |

### Contrast on glass

Text and symbols on glass keep a contrast of 4.5 to 1, at rest and under a finger. Nothing is
measured, and nothing adapts a moment too late: the veil makes it so by construction, for any
content. `GlassTone` has the reason, `ContrastTest` the proof.

What cannot be used now loses most of its color and its light, not its contrast. Its text can still
be read: the fill keeps 25 %, the text gets the ink of a label. Only what has no text to read, the
thumb and the track of a switch or a slider, fades to 45 %.

### Three forms

| Form | When | What is left |
| --- | --- | --- |
| Lens | Android 13 and newer | All of it |
| Frost | Android 12 | Blur, one even veil, the shadow and a drawn rim. Nothing bends or merges |
| Solid | When the user reduces blur effects (*Allow window-level blurs* in older systems), wants high contrast text, or saves battery | A solid surface of the same shape, with the shadow and the rim |

All three are designed, not accidents. A change is looked at in all of them.

A frame with glass should be drawn within 8 ms on a middle-class phone. Blur works
on a smaller copy. Glass that does not change is not drawn again: at rest no screen
asks for a frame, except for [what goes on without an end](#what-goes-on-without-an-end).

## Color

A color is used by what it says, never by how it looks: code reads `Janus.colors` and writes no
color of its own. Color never carries a meaning alone. Every state also has a word or a symbol.

### Color tokens

A percentage is the opacity.

| Token | Light | Dark | Where it may be used |
| --- | --- | --- | --- |
| `ground` | `#F2F2F6` | `#000000` | Behind everything |
| `surface` | `#FFFFFF` | `#16161A` | Cards and groups. In light also the chosen segment |
| `ink` | `#0B0B0F` | `#F7F7FA` | Text and symbols, the filled part of a slider |
| `quiet` | `#0B0B0F` 62 % | `#F7F7FA` 62 % | Labels, units, the second line of a row, what cannot be used now. On solid ground and in the sky of the first steps, not on glass |
| `quietOnGlass` | `#0B0B0F` 74 % | `#F7F7FA` 76 % | The same on glass, whose brightness is only known within limits |
| `well` | `#0B0B0F` 8 % | `#F7F7FA` 13 % | The bed of a solid or round button, of segments and of a field, and at 5 % that of a choice in a sheet. Not for text |
| `hairline` | `#0B0B0F` 9 % | `#F7F7FA` 12 % | Lines between rows, the ground and the lines of a chart, the dot of a day without steps |
| `motion` | `#0FA968` | `#30D158` | Steps, distance, energy, goal, "done": the ring, the chosen bar, the main button, a switch that is on, the mark of the dial, a battery that charges, the cursor. The green of the watch's own interface |
| `motionQuiet` | `#8CD2B2` | `#23703C` | The bars that are not chosen: half way between the ground and the chosen one |
| `heart` | `#E5304A` | `#FF5C72` | Heart rate only, once a watch measures it: its symbol and the chosen bar |
| `heartQuiet` | `#FCA2A2` | `#8E3E49` | The bars of the heart rate that are not chosen, as `motionQuiet` |
| `power` | `#0E86E8` | `#4DB8FF` | The ring that shows where the keyboard is, and nothing else |
| `warning` | `#B25E00` | `#FFB340` | The symbol of what needs the user, and a battery at 15 % or less that does not charge |
| `grave` | `#B91C1C` | `#C92522` | The button that takes something away, and nothing else |
| `onMotion` | `#0B0B0F` | `#0B0B0F` | Text on `motion` |
| `onGrave` | `#FFFFFF` | `#FFFFFF` | Text on `grave` |
| `solidGlass` | `#FCFCFE` | `#26262C` | The glass in its solid form, and the screens of the two in *Compare* |

### The sky of the day

The background is the only place where the main pages have much color, and it says
something: a gradient that goes from the day's first light through noon to evening
blue, and gets a glow of rose as the day's goal comes near. Rose rather than yellow,
which turns to mud over blue. It is dim enough to read on, lies behind the upper half
only, and does not drift: when the minute changes it, it is drawn once.

Two lights lie on the ground. One stands above the screen, the other comes in from the side of the
sun, which goes from the right (100 %) to the left (0 %). Between the hours they are mixed.

| Hour | Above | From the side | Side |
| --- | --- | --- | --- |
| 0 | `#3B4BB0` | `#6A4FC4` | 85 % |
| 5 | `#5566D0` | `#E77FA6` | 100 % |
| 7 | `#6F9BF5` | `#FF9F8A` | 100 % |
| 10 | `#55B2FF` | `#9CC8FF` | 90 % |
| 13 | `#3FA9FF` | `#7FE0E6` | 50 % |
| 17 | `#6A9CFF` | `#FFB199` | 10 % |
| 19.5 | `#6A66E0` | `#FF7F8E` | 0 % |
| 22 | `#4552C4` | `#8A55CC` | 15 % |
| 24 | `#3B4BB0` | `#6A4FC4` | 15 % |

- Their strength is 46 % in light and 40 % in dark. On Activity and Watch, where there is more to read, it is
  seven tenths of that.
- The glow of the goal is `#FF8F7A`. It begins at half of the goal and takes up to seven tenths of the
  light from the side.

### Before there is a watch

There are no steps then and no goal, so there is no green and no hour of the day either. The pages
from the welcome to "Ready" have the colors of the launcher icon. When the watch is there, their sky
gives way to the background of the day. No other page uses them.

| Token | Light: dawn | Dark: night | Where it may be used |
| --- | --- | --- | --- |
| `sky` | 0 % `#B3C3FF`, 24 % `#D0CBFB`, 45 % `#F3DDE9`, 62 % `#F7EEF1`, 80 % `#F2F2F6` | 0 % `#172150`, 34 % `#0F1534`, 62 % `#080A18`, 100 % `#05060C` | From the top down, nearly the ground of the other pages at the thumb |
| `glow` | none | `#FF7F8E` 10 %, `#5A6BFF` 16 % | At the left edge and at the right one, where the icon's ring is warm and cool |
| `stars` | `#FFFFFF` 95 % | `#FFE9D6`, `#FFFFFF`, `#D9E2FF` | The Milky Way, behind the upper half. Warmer on the left and cooler on the right |
| `sun` | 0 % `#FFB077`, 36 % `#FF6F9C`, 66 % `#A45CFF`, 100 % `#4668FF` | 0 % `#FFB077`, 36 % `#FF6F9C`, 66 % `#A45CFF`, 100 % `#4668FF` | From its lower left, what was, to its upper right, what comes |
| `onSun` | `#FFFFFF` | `#FFFFFF` | The mark on the sun. For a symbol, not for text |
| `accent` | `#5548EA` | `#5548EA` | The one button that leads on |
| `onAccent` | `#FFFFFF` | `#FFFFFF` | Its text |

- The stars are always the same ones and do not twinkle: nothing moves without a cause.
- No star is behind a word, and the lines and the sun fade before they reach one. So every word
  keeps 4.5 to 1, wherever large text or a small phone puts it.

### Contrast on solid ground

Text needs 4.5 to 1, and what else has to be told apart 3 to 1. `ContrastTest` holds the text to it on
every ground, on glass and in the sky of the first steps as well, pressed and disabled.

| Pair | Light | Dark |
| --- | --- | --- |
| `ink` on `ground` | 17.6 | 19.6 |
| `ink` on `surface` | 19.6 | 16.9 |
| `quiet` on `ground` | 5.4 | 7.4 |
| `quiet` on `surface` | 5.6 | 7.0 |
| `quiet` on `solidGlass` | 5.5 | 6.3 |
| `onMotion` on `motion` | 6.5 | 9.7 |
| `onGrave` on `grave` | 6.5 | 5.6 |
| `onAccent` on `accent` | 6.0 | 6.0 |
| `motion` on `surface` | 3.0 | 8.9 |
| `motion` on `ground` | 2.7 | 10.4 |
| `motionQuiet` on `surface` | 1.8 | 3.0 |
| `heart` on `surface` | 4.3 | 6.0 |
| `heartQuiet` on `surface` | 1.9 | 2.5 |
| `power` on `surface` | 3.8 | 8.3 |
| `warning` on `surface` | 4.7 | 10.1 |

Three of them are below 3 on purpose. The ring on Today lies on the ground, and the bars that are
not chosen shall step back. None says anything alone: the number and the goal are in the ring in
ink, and the chosen day is named above the bars.

## Type

The watch uses Instrument Sans for Latin text and Noto Sans SC for Chinese. The app
uses the same Latin face for numbers and titles, so that both screens look like one
product, and the phone's own font for everything longer.

### Type scale

Sizes and lines are in sp. The spacing is a share of the size. Code reads `Janus.type`.

| Token | Size | Line | Weight | Spacing | Face | Use |
| --- | --- | --- | --- | --- | --- | --- |
| `hero` | 76 | 80 | 550 | −3 % | Instrument Sans | The one number of a screen |
| `figure` | 30 | 34 | 550 | −1.5 % | Instrument Sans | The number of a card |
| `title` | 32 | 38 | 600 | −1.5 % | Instrument Sans | The name of a screen |
| `headline` | 20 | 26 | 600 | −0.5 % | Instrument Sans | The name of a card or a sheet, and the text of a field |
| `action` | 17 | 22 | 600 | 0 | Instrument Sans | What a button says, and the name of a watch |
| `body` | 17 | 24 | 400 | 0 | The phone's | Text and the rows of a group |
| `label` | 13 | 18 | 500 | 0 | The phone's | Units, captions, the second line of a row |
| `tabular` | 13 | 18 | 400 | 0 | Instrument Sans, figures of one width | The names along the axis of a chart, 600 for the chosen one |
| `place` | 12 | 15 | 600 | 0.5 % | Instrument Sans | The names in the navigation bar |

A few things take a share of a token, because they are the same thing in less room:

| Where | Size |
| --- | --- |
| The number of the dial | 74 % of `hero` |
| The steps of the chosen day on Activity, and its range on Heart rate | 68 % of `hero` |
| Segments | 15 sp of `action` |
| The status capsule | 88 % of `action` |
| The line under the steps on Today | 15 sp of `label` |

### Figures and units

- Each figure has its own width, as text of this size should. While a number rolls the widths change
  along with it, so that nothing jumps. Only the names along an axis have figures of one width.
- A number that has no room gets smaller, and is never cut.
- A unit stands beside its number at 56 % of the size, in quiet ink, with one gap of that size between
  them, in every language. Whether it stands before or after is up to the language.
- Numbers, dates, hours and units are written by `Formats` in `ui:screens`, with the language and the
  region of the phone. No text has a unit or a number format in it.

### Chinese beside Latin

- Instrument Sans has Latin only. For every other script the phone's own font steps in, glyph by glyph,
  with the same size, weight, line and spacing. So a number in a Chinese title still has the face of
  the watch.
- No token has a second size for Chinese, no text is slanted, and none is in capitals for emphasis.
- A Chinese text is written as a person would say it, not translated word by word, and is as short.

### Large text

Sizes follow the user's font scale up to 200 % without cutting anything, and what holds text
grows with it. Only the bar and the segments have a height of their own, which grows by 20 dp and 12 dp up to
200 %. Three things stop growing where they have no more room: the names in the bar, the segments, and a
rolling number. A symbol grows half as much as the text beside it. Where a value has no room beside its
name, it goes below.

## Space and shape

### Distances

A grid of 4 dp. All values are in dp.

| Token | Size | Use |
| --- | --- | --- |
| `hair` | 4 | Between a word and the word that belongs to it |
| `small` | 8 | Between a symbol and its text, and beside a sheet |
| `card` | 12 | Between cards |
| `medium` | 16 | Between the parts of a sheet, and between the title of a row and its value |
| `margin` | 20 | Beside a screen, and inside a card |
| `large` | 28 | Between groups, and above the button of the page that rings |
| `target` | 48 | The least a finger is offered |
| `mainTarget` | 56 | Main actions, and a row |
| `bar` | 64 | The height of the navigation bar |
| `readable` | 520 | No line of a screen is longer, however wide the window |

The pages before there is a watch, the page that rings, and the title and the words of a sheet have 24 dp
at their sides.

### Radii

Corners are continuous curves, not arcs: they ease into the curve over 60 % of the radius more, as
far as the side has room. Controls are fully round. A shape inside another has the outer radius less the
distance.

| Token | Radius | Use |
| --- | --- | --- |
| `card` | 28 | Cards and groups |
| `sheet` | 36 | Sheets |
| `inner` | 20 | The ring of the keyboard. Also for a row or a bed that lies in a card, 8 dp from its edge |

A field has 18: it stands 20 dp from the edge of a sheet, nearly the 36 of the sheet less that distance.

## Motion

### Springs

Every movement ends in one of three springs. Code reads `Springs`.

| Token | Stiffness | Damping | Use |
| --- | --- | --- | --- |
| `answer` | 700 | 0.75 | Answers a tap. Begins on touch down |
| `travel` | 380 | 0.9 | Something goes to another place. Starts at the thing touched, and follows the back gesture |
| `arrive` | 120 | 1 | A value arrives |

What follows a finger has no spring: it moves in the same frame. What a finger pulls out goes back when it
lets go, also when the pull can do nothing at that moment, as while the watch is synced.

With *remove animations* a new state is simply there, and what goes on without an end does not begin.

### What moves

| What | How | Spring |
| --- | --- | --- |
| Glass under a finger | Swells by its *swell*, gives way by 6 dp at most, and light gathers under the finger | `answer` |
| A row, a card, a solid button | 6 % of ink while pressed, half of it under a pointer | `answer` |
| The ring of the keyboard | Fades in around what has the focus | `answer` |
| The mark in the bar and in segments | Becomes a lens, catches up with the finger once and is then where it is. It stretches with its speed by 18 % at most. Let go, it settles on what is chosen | `answer`, then `travel` |
| The thumb of a switch | Goes to the middle as glass until the watch has confirmed, then to its side, and the track takes the color with it | `travel` |
| The thumb of a slider | Follows the finger, as glass. It stays glass until the watch has confirmed, and goes back if it refuses | `answer` for the glass, `travel` for the way |
| The ruler of the dial | Follows the finger, runs on a little and stops at a line | `travel` |
| The drop beside the bar | Flows out of the bar and back in, and gets as wide as its word | `travel` |
| The action in the drop | The old one shrinks to 70 % and fades, the new one comes the same way | `travel` |
| The bar on a page below a place | Draws together into the way back | `travel` |
| Between the places | The pages move sideways by an eighth of the width, as they lie in the bar | `travel`, the old one fades with `answer` |
| To a page below and back | It comes from the side over a third of the width, and what it covers shrinks to 94 % | `travel` |
| A row that opens in its place | What it says comes out from under it and pushes down what is below, while its symbol turns over | `travel`, closing the text fades with `answer` |
| A sheet | Comes up from below the edge while the page behind it gets darker, by 22 % in light and 45 % in dark. It follows a pull, and the back gesture by getting up to 8 % smaller | `travel` |
| The dot at a place | Grows out of its middle, and goes back into it | `travel` |
| The bar under a sheet | Goes down and fades as far as the sheet is open | That of the sheet |
| The capsule | Comes from above and goes there. A new word fades in and the capsule takes its width | `travel`, the old word fades with `answer` |
| The drop of a pull | Leaves the capsule with the finger, the harder the further, and the page follows by less than half of that. Let go, it goes back in | `travel` |
| The sync symbol | Turns while it syncs, and comes to rest at the next half turn | `arrive` |
| A number | Its figures roll to the next value, upwards when it grows, the last one first | `arrive` |
| The ring | Grows from what it showed last | `arrive` |
| The bars of a chart | Grow from the ground, or change from what stood there if there were as many | `arrive` |
| The sky of the day | Changes its colors with the hour and the goal | `arrive` |

### The first steps

These belong to the way from the welcome to "Ready", which one sees once. They are richer than the rest
**and kept so on purpose**: they show what a pairing is while there is nothing to do but wait. Do not
make them simpler, and do not use them anywhere else.

| What | How | Spring | Kept |
| --- | --- | --- | --- |
| The phone and the watch | Come closer with each step: 56 dp apart at first and after a failure, 26 while connecting, 8 while comparing, then 26 into each other as one drop | `arrive` | Yes |
| The sun behind them | Rises: 46 dp low, 24, then in the middle. In the end it is smaller, whole inside the one drop, and the edge of the glass thinner around it | `arrive` | Yes |
| Six dots on both | Appear with the screens behind them while the numbers are compared. Dots, not a number that would be wrong | `travel` | Yes |
| The mark on the sun | Grows from 60 % when it is done | `travel` | Yes |
| The figure above the words | Glides when there is more or less for the thumb than before | `travel` | Yes |
| The words of a step | The new ones fade in over the old | `travel`, the old ones fade with `answer` | Yes |
| The watches nearby | Rise by 160 dp from the lower edge, where the phone is, and get their size on the way. A new nearest one grows | `travel` | Yes |
| The sun behind the nearest | Rises with the first, then follows the nearest | `arrive`, then `travel` | Yes |
| The line that says where to answer | Fades in, and says after 8 s where the dialog may be instead | `travel`, the old line fades with `answer` | Yes |
| The sky with the stars | Gives way to the sky of the day when there is a watch, 1.4 s after "Ready" | `arrive` | Yes |

### What goes on without an end

Only here a screen asks for frames at rest. Each of them says that something is under way, and stops
with it.

| Where | What | Once in | While |
| --- | --- | --- | --- |
| Find | A circle travels from the phone outwards | 3.6 s | It looks for watches |
| Pairing | A circle travels outwards from the two | 2.6 s | It connects or sets up |
| The capsule and the drop beside the bar | The sync symbol turns | 1.1 s | The watch is synced |
| The page that rings | Four circles travel outwards | 1.6 s | The phone rings |

### What the hand feels

| Token | Feels like | When |
| --- | --- | --- |
| `tick` | A light tick | A choice passes to the next thing: a place, a segment, a bar of a chart. And a pull is far enough |
| `fineTick` | A lighter one | A step of the slider or the dial |
| `done` | A firm one | The watch is paired |

An error is seen, not felt.

## Controls

Every one has a role, a state and a value for TalkBack, works with a keyboard, from right to left and at
200 % text. The smallest size is that of its target, not of what is drawn.

| Control | When | States | Smallest | Picture |
| --- | --- | --- | --- | --- |
| `GlassButton` | An action that floats over what scrolls or over the sky | Rest, pressed, not to be used | 56 × 56 | [Buttons](#buttons) |
| `SolidButton` | An action in a card or a sheet, where there is glass or solid ground already | The same | 56 × 56 | [Buttons](#buttons) |
| `RoundButton` | One step back or on, beside what it changes. Always with a name for TalkBack | Rest, pressed, not to be used | 48 × 48 | [Round button](#round-button) |
| `GlassBar` | Once, at the lower edge: the places, the one action of the place, the way back | Rest, held, under way, not to be used, without an action, on a page below, with something to be seen | 64 high | [Bar](#bar) |
| `StatusCapsule` | Once, at the top of Today: how the watch is, in a word. For five seconds also what has failed, on every page | A word, a battery, under way, needs the user, pulled | 48 high | [Capsule](#capsule) |
| `SwitchRow` | Something is on or off | Off, on, asked for, not to be used | 56 high, the whole row | [Switch](#switch) |
| `Slider` | An amount one judges by eye, such as brightness | Rest, held, asked for, not to be used | 48 high | [Slider](#slider) |
| `Dial` | A number one knows roughly and wants to set exactly, such as a goal | Rest, held, at an end | 56 high, its buttons 48 | [Dial](#dial) |
| `Segments` | Two or three short words of which one is chosen, for what is on the page | Rest, held | 48 high | [Segments](#segments) |
| `LinkRow` | Leads to a page, or opens a sheet to choose from, and shows the value | Rest, with a value, asked for, not to be used | 56 high | [Rows](#rows) |
| `FoldRow` | Has the rest of what a page says: the reason, the help, the promise in full. May lead on from there | Closed, open | 56 high | [Rows](#rows) |
| `FactRow` | Only says something | One | 56 high | [Rows](#rows) |
| `ChoiceRow` | One of a list in a sheet | Chosen, not chosen | 56 high | [Rows](#rows) |
| `Field` | One line of text. What does not fit cannot be typed | Rest, with the cursor | 56 high | [Field](#field) |
| `GlassSheet` | A question that belongs to the page. Never a chart: that needs solid ground | Open, pulled | Its content | [Dial](#dial) |
| `ConfirmSheet` | Before something is taken away. One sentence says what is lost. The way out comes last, at the thumb | Open, pulled | Its buttons 56 | [Question](#question) |
| `Card`, `Group` | Things that belong together: one thing, or rows with a line between each two | Rest. A card may lead somewhere | A row | [Rows](#rows) |
| `EmptyState` | A page that has nothing yet: why, and what to do | One | None | [Empty](#empty) |
| `ProgressRing` | How much of a goal is done | No goal, begun, past it | None | [Ring](#ring) |
| `BarChart` | One series over time. With a choice it is a control, without it a picture | Chosen, not chosen, nothing that day, not come yet | A bar as wide as there is room: one slides over them | [Chart](#chart) |

- One main button (`MAIN`) on a screen at most, and before there is a watch `BEGIN` in its place. `GRAVE` only
  in a question.
- What the watch was only asked for is never shown as done. A switch and a slider take the new value when the
  watch has confirmed it, and a row that already names it says that it waits.
- What cannot be used now stays where it is and steps back. What can never be used here is absent.

### Buttons

From the top `MAIN`, `PLAIN` and `GRAVE` of glass, then solid. From the left at rest, under a finger, not
to be used. Below, `BEGIN` in the sky of the first steps.

| Light | Dark |
| --- | --- |
| ![The buttons in light](../ui/glass/src/test/screenshots/buttons-light.png) | ![The buttons in dark](../ui/glass/src/test/screenshots/buttons-dark.png) |
| ![The button of the first steps in light](../ui/glass/src/test/screenshots/begin-light.png) | ![The same in dark](../ui/glass/src/test/screenshots/begin-dark.png) |

### Round button

![At rest and not to be used, in light and dark](../ui/glass/src/test/screenshots/control-round.png)

### Bar

A place where something waits to be seen has a dot of 7 dp in ink beside its symbol, and nothing else: no color, no
number, no movement. It is there for what the user need not do now. What does need them has a card. TalkBack hears it in
words after the name. The place that has it takes it away once it was seen.

![The bar in its seven states, in light and dark](../ui/glass/src/test/screenshots/control-bar.png)

### Capsule

![The capsule with a battery, charging, low, under way, with a warning, and pulled](../ui/glass/src/test/screenshots/control-capsule.png)

### Switch

The track is 56 × 32 dp.

![A switch on, off, asked for in both directions, and not to be used](../ui/glass/src/test/screenshots/control-switch.png)

### Slider

The thumb is 34 × 24 dp. It moves by as much as the finger does, wherever that was put down, and never
jumps to it: that would change the value of somebody who only wanted to scroll.

![A slider at rest, held, asked for, and not to be used](../ui/glass/src/test/screenshots/control-slider.png)

### Dial

A line for each step, 12 dp apart, and longer ones at round numbers.

![A sheet with the dial and its button](../ui/glass/src/test/screenshots/control-dial.png)

### Segments

![Segments at rest and held](../ui/glass/src/test/screenshots/control-segments.png)

### Rows

A `FoldRow` is closed, except for somebody who comes from a "learn more" about just that. Each opens by itself, and
is closed again when one comes back to the page.

![Rows that lead somewhere, have a value, wait, cannot be used or only say something, one closed and one open, and a choice](../ui/glass/src/test/screenshots/control-rows.png)

### Field

![A field with a name](../ui/glass/src/test/screenshots/control-field.png)

### Question

![A sheet that asks before the watch is unpaired](../ui/glass/src/test/screenshots/control-sheet.png)

### Empty

![A symbol, a title and a sentence](../ui/glass/src/test/screenshots/control-empty.png)

### Ring

20 dp thick, or as the page says: on Today 7.4 % of its side, which is 216 to 340 dp. Past the goal the head
lies on the ring with a shadow.

![The ring without a goal, begun, on the way and past the goal](../ui/glass/src/test/screenshots/figure-ring.png)

### Chart

The plot is 168 dp high, 96 for the hours on a page and for the resting rate, and 64 on Today. A bar is 24 dp wide at
most.

![A week with a chosen day, one without steps and two that have not come yet](../ui/glass/src/test/screenshots/figure-chart.png)

What has a lowest and a highest hangs between the two, round at both ends. Its height alone does not say where
it hangs, so there are up to four fine lines with their numbers beside the plot, which does not begin at 0. A
single value is a bar 4 dp high. On Today, where a card has the numbers in words, the lines are left out.

![A week of heart rates: a chosen day, one without any, one with a single value and two that have not come yet](../ui/glass/src/test/screenshots/figure-chart-range.png)

## Symbols

The small icons are in `Symbols`, drawn for this app.

- A grid of 24 × 24, lines of 1.8 with round ends and corners. The three bars of Activity are 2.6, as
  they are nothing but lines. Filled parts are for dots and small signs, never for a whole symbol.
- One ink, that of the text beside it. Only a symbol that says what a color says has the color: a warning, the
  tiles on Today, the heart of its card.
- They grow with the text beside them, half as much: at 200 % text one and a half times.
- What points along the way of reading, back and on, is mirrored from right to left. A clock, a watch
  and a sync are not.
- A symbol without words beside it has a name for TalkBack.

| Size | Where |
| --- | --- |
| 16 | At the end of a row or a card: it leads on, it opens, or it waits |
| 18 | In the capsule, in a tile, beside "goal reached" |
| 22 | In a button, the mark of a choice, the drop of a pull |
| 24 | In the bar, in a round button, in a card that needs the user |
| 34 | In a watch found nearby |
| 44 | On an empty page, and on the page that rings |
| 48 | The mark on the sun |

## Screens

[Pictures of all of them](../ui/screens/src/test/screenshots/) are with the tests of `ui:screens`.

```mermaid
flowchart LR
    Welcome --> Find --> Compare --> Today
    Welcome --> App["About this app"]
    Today <--> Activity
    Today <--> Watch
    Today --> Heart["Heart rate"]
    Watch --> Settings
    Watch --> WatchUpdates["Watch updates"]
    Watch --> About["About this watch"]
    Watch --> AppUpdates["App updates"]
    Watch --> Music["Music on your watch"]
    Watch --> Privacy
    Watch --> Licences
    Watch --> Developer["Developer options"]
    App --> AppUpdates
    App --> Privacy
    App --> Licences
    App --> Developer
```

**The two and the sun.** Phone and watch are two pieces of glass in front of a rising
sun. The further the pairing is, the closer they are and the higher the sun; in the end
they are one drop with the whole sun in it. After a failure they stand apart again. It
happens under the sky of the [icon](#the-icon), and the sun has the light of its ring: warm on
the side of what was, cool on the side of what comes. The way to a watch is a door, and Janus
stands in it.

**Welcome and find.** One sentence, one button at the thumb. The permission is asked
for when the button is pressed, with the reason above it. Watches nearby rise as drops
of glass, the nearest largest and lowest, and the sun rises behind it. One tap pairs.

**Compare.** The system shows the six digits, in a dialog that covers the middle of the
screen. Behind it stands "Same number on both?", and below it, where it can still be read,
one line that says where to answer. After eight seconds without an answer the line says
where the dialog may be instead: Android can put it among the notifications.

**Today.** The hero is a ring with the steps in it and the goal below. A glass capsule at
the top says how the watch is: connected, battery. Below the ring what else the watch counts:
distance, active energy, a tile for each. Then the day by the hour, small: a tap leads to
Activity. Then the heart rate, if the watch has one: the latest with its age, the range of the day, and its
hours, small. A tap leads to its page. The main action is to sync. Pulling down does the same, once for
each pull: a drop leaves the capsule, and goes back in when the finger lets go. What went wrong
is told in the capsule for five seconds; what needs the user stays, as a card above the ring
with the way out.

**Activity.** A week as bars, the day chosen by touching or sliding over them, its hours
below. The switch between week and month is below the chart, where the thumb is. The
average and the best day in words. A day or an hour that has not come yet is empty; one
without steps has a dot.

**Heart rate.** Built as Activity is, so that nobody has to learn it: the range of the chosen day, large, a week or
a month of days as bars from the lowest to the highest, the switch below the chart, and the hours of the day on the
same scale. Last the resting rate of the same days. It changes by a few beats only and has a scale of its own. Its
card is there only if the watch has said one for any of these days.

- The app says what was measured and when, and never whether that is high, low, good or bad: no zones, no colors for
  them, no advice, no notification. One line at the end of the page says that Janus and the watch are no medical
  devices. It stands there only: a warning that is everywhere is read nowhere.
- The latest one says how long ago it was within the last hour, and when it was before that. The watch tells it
  before it gives the quarter of an hour that it belongs to. Until then the app adds it to its day and its hour, so
  that it is never outside of the range beside it.
- It is the watch that measures by itself, or does not. The switch is among its settings, with the daily goal, and is
  called *Measure heart rate all day*, as the watch has it as *Measure All Day* among its own. What was measured stays
  on the page when it is off.
- The unit beside a number is short, *bpm*. TalkBack reads "beats per minute", and each bar as a sentence.

**Watch.** The watch itself, drawn, with its name and battery. The main action is to find
it. Below are two groups, and their headings say whose the thing is that one changes:

| Group | Rows |
| --- | --- |
| Watch | Settings, Watch updates, About this watch |
| This app | Stay connected, Music on your watch, Notifications, Language, Version, App updates, Privacy, Licences, Developer options |

Last and apart, without a heading: unpair.

- The settings are always in their place. Without a connection the row cannot be opened,
  steps back like all that cannot be used now, and its second line says what is missing. Only
  a watch that has said it has no settings has no such row.
- The notifications and the language of the app belong to the system, and these rows lead to its
  pages. Android 12 has no language for a single app: there the row is absent.
- *Music on your watch* says *On* or *Off*, which is whether Android lets the app see what plays. It stands in
  the app's group, as it is this phone that allows it. Only a watch that has said it takes music has the row.
  While that one is away the row steps back like the settings, without a value.
- What only some watches have is not mentioned before the watch has said that it has it. It is simply not there, on
  no page and in no notification: no row that cannot be used, no line that something is missing or how much, no hint
  that an update would bring it. What the watch said last also counts while it is away. *Watch updates* is there for
  every watch and says the same of each: which version is newer, and what its release says of itself.
- About this watch has what the watch says of itself and nothing to do, with the versions of JanusOS and of the boot
  manager. A watch that does not say the second has no row for it, and *Watch updates* says why. What is about the app is
  in the app's group: its version in the row, its updates, its privacy and its licences on a page each.

**Settings.** What this watch lets one change, in groups: the screen, time and language, peace and quiet, the
reminder to get up, you and your watch. If the connection goes while the page is open, the last known values
can still be read. A question comes as a sheet of glass at the thumb, not as a dialog in the middle. The
brightness is a slider, the goal is set on a ruler that moves under the finger.

A switch says with its name what it does and has no second line. *Set time automatically* stands above the
24-hour clock: first whose time it is, then how it is written. Whoever turns it off
sets the clock on the watch: the app has nothing for that, and says nothing about a time that is
not sent. A watch without the switch has no such row and gets the time as ever. The drawn watch
keeps the time of the phone: it is a picture of the watch, and nobody reads the clock from it.

The row *Language* names the language the watch speaks now, and *Same as phone* below its own name while the
watch goes by the phone. Its sheet is one choice with one mark, not a switch and a list. *Same as phone* is the
first, and its second line says what happens if the watch does not have the phone's language. Then come the
languages of the watch, each by its own name. Who chooses one of them keeps it, also if the watch speaks it
already as the phone's, until they go back to the first. The row then keeps the language of the moment and says
that it waits: which one it will be is up to the watch and the phone. A watch that knows no such difference has
its languages alone, and no second line in the row.

*Vibration* and *Do Not Disturb* stand together: both say when the watch leaves its user alone. The switch is
called *Do Not Disturb every day*: the app does not know whether it is on now, and says nothing about it. That it
can be turned on by hand on the watch stands in the sheet of its hours. Below each switch that needs one
is its period as one row, *Quiet hours* or *Between*, with "22:00 – 07:00", in the way the phone writes a
time. The row stays when the switch is off, so that one can set the times first.

The sheet of a period has the two moments as segments, each with its name and its time, and one dial below for
the one that is chosen, in steps of a quarter of an hour. A time in between, set by somebody else, is shown as
it is and stays until the dial is moved. One line below says when the end is on the next day. If both moments
are the same, that line says that they have to differ, and the button cannot be used. Nothing is sent before
the button: half a period is none.

**Music on your watch.** What it is for in one sentence, and one button that leads to Android's page for it. What
Android asks there sounds worse than it is, so one line above the button says it first: Android will mention
notifications, and Janus never reads them. Why that is so is in a row that opens, and in another one below the
button is what to do if Android does not let the switch be turned on, with the way to the app's page in Android's
settings. That it is not allowed yet nobody needs to be told beside such a button. When it is allowed, the
line, the button and the help are gone, and the row *Access* leads to Android.

**Watch updates and App updates.** Whether there is something newer, on two pages, as the two are brought up to date in
different ways and nobody has to know of the one to do the other. The watch's page has two groups that look alike:
JanusOS, and the boot manager with one sentence of what it is. The app's page has the app alone, without a heading. Each
of the three has the version there is, one sentence, and a button only where there is something to do.

| The sentence | When | Button |
| --- | --- | --- |
| Which version is newer, and of which day. What is new is in a row that opens | There is one | *Open the download page* for the app, *Update the watch* for the others |
| *This is the newest version.* | Only if it was compared | |
| Why nobody can tell, and what helps: look first, look again, update the app first, pair a watch | Else | *Look on the setup web page* where that page knows more. For an app that cannot read the list its download page, and on the watch's page *App updates*, which leads there |

- Below them stands the day all of it is from, and why the last look brought nothing. What was read before stays, with
  its day. While it looks the button says so and waits, and nothing else on the page moves.
- *Look now* is always there. One button of the page stands out: the first that makes something newer, or else this one.
  It looks for both pages, as there is one list: the other one has the same day.
- *Look once a day* is on each page for what the page is about, and off at first. Its second line is the promise: it
  reads one public list and sends nothing. As it is turned on Android asks whether the app may notify, if it has not
  asked yet. With both on it is still one look a day.
- The app installs nothing. The way to the page that does is a sheet that says step by step what will happen: the watch
  disconnects, the browser opens and has to be Chrome on a phone, what to choose there, and how to come back. Then one
  button, and below it the address for a computer, which can be shared. The page of the app needs no such sheet.
- While the browser has the watch, a card says so with *Connect again*: on Today, on the page Watch, and at the top of
  *Watch updates*, where whoever comes back finds it.
- Something newer that the user has not seen is *New version* in the row that leads to its page, and a dot at the last
  place of the [bar](#bar), which stands for both. To open a page takes away its own mark and leaves the other's.
- A notification says whose version is new, *New version of Janus* or *New version for your watch*, and leads to that
  page.

**The boot manager** is called that in English, and 引导器 in Chinese. Where a page names it first in Chinese, the name
of the program stands behind it: 引导器（Janus Boot Manager）. A notification and the steps of a program on its way to
the RAM have the short name alone. It has no other one. The setup web page calls it the same, and explains it in the
same sentence.

**Privacy.** A row for each promise, closed: where the data is, when the app uses the network, what is kept, what plays,
how it is deleted. The one about what plays is there only for a watch that takes music. The heart rate is named only if
the watch has one, or if that of an earlier watch is still on the phone.

**Licences.** What the app is made of, a row each with the name of its licence: Janus and its typeface, then
the libraries. A row leads to a page that says who made it, for those two with a sentence in the
user's language, and has every licence in full, word for word and in English, the only form that
counts. The texts were broken into lines for a terminal. Here they are paragraphs of the body size, so
that they can be read at 200 % too. The way back leads to the list.

**About this app.** What of the app's group does not need a watch, on a page of its own: notifications, language,
version, updates, privacy, licences, developer options. The way there is a quiet link on the first page, below
everything else. On a small phone the two figures of that page stand lower, so that all of its text has room above the
link.

**Developer options.** The last row of the app's group, for whoever makes the watch's software. Its page has one
switch, off at first, with one sentence that says who it is for and nothing of what is behind it. While it is off
there is no other trace, on no page. On, a row *Load a program into RAM* stands below it. Whoever turns it off
while a program is loaded stops that too. It is one page with two ways in, by *About this app* and by the watch:
who has no watch yet, or one that knows no JanusOS, needs it most.

**Load a program into RAM.** One page that goes from step to step, with its buttons at the thumb. The web page does the
same, and the words are the same: a program is *loaded*, and what takes it is the watch's *boot manager*. *Janus Boot
Manager* is the name of a program or of a watch that is looked for.

| Step | Largest | Below | Button |
| --- | --- | --- | --- |
| No file | How long the program runs, and that what is installed stays | | *Choose a file*, Android's own page for it |
| Not such a file | That it cannot run from RAM | Why, in one sentence | *Choose another file* |
| A file | What it is: JanusOS or Janus Boot Manager, with its version | The model it is made for by its name, if the file says so. The watch it goes to, a row that opens if there is more than one. With a sign, that a JanusOS which is made to be installed can change the settings and the system | *Load* |
| The question, a sheet | *Load JanusOS 0.0.1?* | *It is not installed, and gone after a restart. Only load files you trust.* Then that it has to be made for this watch, and that the watch restarts now and loses what is in its RAM. Before all that, once more, what a JanusOS that is made to be installed can change | *Load*, *Cancel* |
| The number | Six digits in the ring, with a gap after the third, and the ring is the time left | That it has to be the same on the watch, and to be allowed there | *Stop* |
| Under way | The percent, in the ring | What is done now. If the watch is busy, what its user can do about it | *Stop*. Once all is sent nothing can be taken back, and it is *Stop waiting* |
| It runs | The full ring, in green | What runs, and until when. With a paired watch: that the phone finds it again after that, and what pairing with this one would cost. Not with a JanusOS that is made to be installed: it has the address and the keys of the installed one, and is the paired watch to the phone | *Done* |
| It did not work | The ring, empty, with a sign | What happened, then why, with the watch's own words if it has any, then how the watch is now | *Try again*, *Done* |

- A JanusOS that is made to be installed does from RAM what it always does. It is warned of and not refused, and it is
  no step more. Of a program that nobody can tell this of nothing is said: only load files you trust.
- The screen stays on while a program is sent. That needs no permission.
- Each end says how the watch is. If the app does not know, it says so, and that a restart brings back what is
  installed: that is always true.
- A reason that has no words of its own is shown by its name: here a developer reads it.
- The capsule says meanwhile that the watch is in use for this, and leads back to the page. In another app the
  notification does, with a button to stop.

**Ringing.** While the watch looks for the phone, one page covers all others: which watch it is, and one
large button, "Found it", for a hand that reaches under a cushion. The way back stops it as well. A tap
beside the button does nothing.

The navigation is one floating glass bar with three places at the lower edge, and beside
it a drop with the one action of the place. Where there is no action, the drop flows back
into the bar. On a page below a place, the bar draws together into the way back.

## The icon

<img src="../art/icon/icon.png" width="240" alt="A ring of glass, half warm and half cool, with the Milky Way running through it">

Janus has two faces, one for what was and one for what comes. The icon is that god as a thing
of glass: a band with a half turn in it, closed to a ring. It seems to have two sides, a warm
one and a cool one. Follow it with a finger and you come from one to the other without ever
crossing an edge: past and future are one side of the same time. The Milky Way runs through the
ring as the river of time runs through the door.

| Form | Where | Is |
| --- | --- | --- |
| In color | The launcher, the start of the app | One opaque picture of 108 × 108 dp. A launcher shows the middle 72 dp or less, in a shape of its own |
| In one color, with stars | A themed icon, in the colors of the wallpaper | The two loops of the ring as one line of 4.2 dp, on the same grid, with seven stars. The line stops 4.6 dp before the place where it passes behind itself |
| In one color, alone | Notifications and the status bar | The ring without stars and without room around it, 24 dp. Still clear at 16 pixels |

- **Free space.** The ring fills the middle 66 dp, which every mask shows. The sky goes on to the edge,
  21 dp on each side, so that no launcher finds an end when it moves the icon. Nothing else stands there.
- **One layer.** Ring and sky are not two layers, because the stars run through the ring and its glass
  bends them. The form in one color is drawn anew, not traced.
- When the app starts, Android shows the icon in a circle on the ground of the theme.

What must not be changed:

- The half turn, that the ring is closed, and that it lies from the lower left to the upper right.
- Warm at the lower left, for what was, and cool at the upper right, for what comes. The sun and the sky of
  [the first steps](#before-there-is-a-watch) have the same light in the same order.
- The Milky Way through the ring, from the upper left to the lower right.
- Nothing stands in for a watch, a phone or a letter, and nothing is added for a season, a version or a
  number.

[`art/icon`](../art/icon/README.md) has its source and says how it is made.

| Light | Dark |
| --- | --- |
| ![The icon in three masks and four sizes, moved by a launcher, and in one color, on a light ground](../ui/screens/src/test/screenshots/icon-light.png) | ![The same on a dark ground](../ui/screens/src/test/screenshots/icon-dark.png) |

## Do and do not

| Do | Do not |
| --- | --- |
| Make one thing the largest on a screen | Let two things compete for the first look |
| Put what is touched into the lower half | Put the navigation or the main action at the top |
| Lay numbers, charts and long text on solid ground | Lay glass on glass, or a chart on glass |
| Take a style, a token, a spring | Write a color, a radius or a duration of your own |
| Leave out what the watch does not measure | Show 0, a dash or an example |
| Say one thing in one sentence, and the rest in a row that opens | Explain what nobody has asked, or say that all is well |
| Say how old an old value is | Show an old value like a new one |
| Move a switch when the watch has confirmed | Move it at once and take it back later |
| Leave what cannot be used now in its place, and say why | Let it disappear, or hide the reason |
| Say what a color says also in a word or a symbol | Let green or red alone tell something |
| Keep green for steps, goal and "done" | Use it because a page looks empty |
| Keep the colors of the icon for the first steps | Take them over to the main pages |
| Let a movement begin at the finger and end in a spring | Let something move by itself to get attention |
| Fade glass in a layer with room for its shadow | Fade it with a plain fade: the shadow ends in a box |
| Ask in a sheet at the thumb, with the way out last | Open a dialog in the middle of the screen |
| Let a unit and a number be written by `Formats` | Put a unit, a number or a date format into a text |
| Write each text in both languages as a person would say it | Translate word by word, or count on its length |
