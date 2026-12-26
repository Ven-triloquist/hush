# Hush design

Standing design record. Read this before changing any screen; update it when a decision changes.

## App Read
APP READ: rules / automation app for Ven, lively-but-tidy language, the main screen answers
"is Hush running, what did it do today, and what are my rules" at a glance.
dials: EXPRESSION 5 · MOTION 3 · DENSITY 6 (branded hero cards and categorical colours,
plain motion, dense rule list)
network: local-first, no INTERNET permission, offline N/A
signature element: the violet header card on Rules (status pill + today's counts)

## Dials
EXPRESSION 5 · MOTION 3 · DENSITY 6. A rules app wants dense lists and clear on/off state;
colour carries meaning (action categories, warnings) rather than decoration.

## Nav Read
```
NAV READ
destinations (3): Rules · History · Settings        (NavigationBar)
screens:
  rules            tab root     → task edit/{id}, task new, task new/{pkg} (full-screen, X + Save)
  history          tab root     → Summary app tap filters the list (‹ Summary chip; back returns to Summary)
                                → search field on top covers all 14 days (back clears it)
                                → sheet notification detail → task new/{pkg}
  settings         tab root     → push log
  log              push (back arrow)
entry points: new ← FAB (Rules) · new/{pkg} ← History detail / Summary "Make a rule" / suggestion "Edit first"
sheets: apps, contains, condition, action, test on History (editor); notification detail (History)
back: system back = top-bar back; editor asks before discarding changes; History app filter → Summary;
      back on History/Settings returns to Rules (BackHandler in App.kt)
deep links: none (Hush's own notifications open the original app)
max taps to any core screen: 2
```

## Tokens (live in ui/Theme.kt)
- Accent: violet, primary #6C4DFF light / #A996FF dark
- Neutrals: violet-tinted greys (background #F6F4FD / #0E0B1F, surfaceContainer, surfaceContainerHigh)
- Header gradient: #3A2BC9 → #6347EB → #8E3FD6, used on: the Rules header card and the History hero, one per screen
- Categorical gradients: one per action category (silence, attention, delay, change, dismiss,
  automation, copy, system), used on the editor's sentence card, the TapPad, pills and dots.
  `Gradients.solid(c)` is the first stop, for small marks.
- Warning: `Gradients.warn` (notification-access card); inline warnings use `Note(warn = true)` in the error colour
- **Contrast rule:** text sits at the top-left, where a linear gradient starts, so the FIRST
  stop of every gradient must give white text at least 4.5:1 (checked at 0.9 alpha). Captions
  on gradients use white at 0.9, never lower.
- Shapes (`HushShapes`): extraSmall 8 (fields) · small 12 (chips, rows) · medium 16 (cards) · large 24 (hero cards, sheets, dialogs)
- Type: hero number = headlineMedium bold tnum (`BigStat`) · titles = titleMedium · body = bodyMedium · captions = labelMedium
- Icon style: Filled (`Icons.Default.*`, material-icons-core only)

## Patterns
- Results and errors while a screen is visible: snackbar via `rememberNotify()`; Toast only from the service.
- Explanations under a form: `Note(...)` lines with an info icon, not cards.
- Loading: `SkeletonRow` placeholders and "–" for numbers that aren't known yet.
- Haptics: `confirmBuzz()` on saving a rule or adding a suggestion, `tick()` on slider steps. Nothing else.
- Lists animate insert / remove / move with `Modifier.animateItem()`.

## Decisions and exceptions
- 2026-12-10 Violet brand kept (it matches the icon); exception to the skill's indigo ban.
- 2026-12-10 Settings stays a bar tab (decided). Without it only Rules and History remain, which is too few for a bar, so a gear would mean no bar at all and History behind a button. Settings also carries live status (access, sound control) that Ven checks often.
- 2026-12-10 0.3.1: gradient stops deepened for contrast; History/Settings own gradients removed;
  letter-in-circle markers replaced by a category dot; editor notes became lines.
- 2026-12-13 0.4.0: in-app updates. "Version available" in Settings is a card in the CHANGE (teal)
  gradient, the only coloured card on that page, and only while an update waits; the Rules page
  shows a plain card with a teal dot that leads there. No new gradient added.
- 2026-12-13 0.5.0: the user asked for active update prompts (same in PageWatch and WristLink): one
  notification per version on its own "Updates" channel, and an AlertDialog on app open (Update now /
  Later). The dialog only shows on the tab screens, never over the rule editor.
- 2026-12-26 0.7.0: History rows are one shared `EntryRow`, also used by the rule test sheet, where a
  note (why the rule left it alone) takes the place of the outcome pill. While searching, the hero card
  and day chips make room for one line with the number found.
- Open: the notification permission is asked on first launch (tell #52); better at the moment a
  rule first needs Hush's own notifications.
