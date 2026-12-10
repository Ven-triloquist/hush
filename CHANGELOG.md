# Changelog

## 0.3.0
- **Rule suggestions**: a card on the Rules page for an app that sends a lot and whose notifications you mostly swipe away without opening (at most two cards, never a notification). **Hold them until 12:00 or 18:00** adds that rule with one tap; **Edit first** opens the editor with it filled in, so you can change anything. **Not now** can come back after two weeks if fresh numbers still show the same; **Never for this app** stays off until you reset it in Settings.
- Suggestions start after 3 days of counting and look at the last 7 days. Apps that a rule already names are left out.
- Hush now counts, per app, new notifications and whether you tapped or swiped them (no titles or text), for 14 days. Settings → Rule suggestions switches this off and deletes the counts.

## 0.2.3
- History → Summary: tapping an app now shows only that app’s notifications (tap ✕ on “Only …” to see all again). The “Make a rule” button sits next to it.
- Rules page: a search box (shown once you have two or more rules). It searches each rule’s name and its whole sentence: apps, words, conditions and action.
- “Contains” matching ignores special spaces and curly apostrophes, so “02:32 PM” and “it’s” match however Android writes them. It also reads the summary and info text some apps use.

## 0.2.2
- History keeps your choices (All/Summary, Today/7 days, Newest/Oldest first) when you switch tabs or open a rule; every tab keeps its scroll position too.
- Tapping a notification in History now offers **Make a rule for messages like this**: the rule starts with that app and “contains” its title. The message text is offered in the “contains” sheet as a tap-to-add suggestion. The old button (a rule for the whole app) is still there.

## 0.2.1
- Rule editor: the keyboard no longer covers the rule name (and Secret text) field; the page scrolls up to keep it in view.

## 0.2.0
- **New condition “has been showing for …”** (15 min, 1 hour, 3 hours, 12 hours, 1 day, 3 days, 1 week): the rule runs on notifications that have been sitting there that long, instead of when they arrive. The clock starts when the notification arrives or last changes.
- Works with Dismiss, Batch, Batch every, Add snooze button, Speak, Remind me and Custom alert. Other actions are greyed out for these rules.
- Hush checks with one alarm, set for the next moment a notification reaches its age, so it also works while the phone sleeps.
- History shows “Showing for …” for these. New idea to add with one tap: clear notifications older than a day.

## 0.1.0
- **Rules as sentences**: “When I get a notification from [app] that [contains …] [+ condition] then [action]”. Tap any bold part to change it.
- **Pick apps** with a search box (one, several, or any app).
- **Contains**: words or phrases (any of them), “doesn’t contain”, or nested AND/OR groups.
- **Conditions**: time of day and days, screen on/off, in a call, Do not disturb, ringer mode.
- **Actions**: Mute, Cooldown, Dismiss, Batch at set times, Batch every few hours, Snooze button, Secret, Sticky, Copy code, Speak, Remind me, Custom alert (your own vibration pattern, recorded by tapping, and your own sound), Remove from history.
- **Rule menu**: disable for a while, move up/down (higher rules win), rename, duplicate, delete.
- **History**: today’s or the last 7 days’ notifications, all or per app, with a per-hour chart; tap one to make a rule for that app.
- **Settings**: sound control (shows whether Android confirmed it), which notifications rules look at, speak options, history, backup (export/import), language, log, updates.
- Ideas to add with one tap: copy verification codes, calm down busy chats, quiet nights.
