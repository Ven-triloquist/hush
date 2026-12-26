# Changelog

## 0.8.1
- **History** puts messages from one chat that follow each other in one row. Tap **Show 4 more** to see the others. A search still shows every message it finds.
- **Hidden stays hidden**: a message hidden by a Secret rule no longer shows up in the copy another rule makes of a later message in that chat.
- **After a restart** Hush’s own pinned and changed copies come back first, also when there were a lot of notifications.
- **Import** skips rules this version of Hush doesn’t know and tells you how many. They used to turn into Mute rules.
- **Updates**: when something goes wrong, Hush says what in your own language.

## 0.8.0
**New pages**
- **History**: the days stay on top, with search behind the magnifying glass. Each notification starts with its own title and text; below that are the app and what Hush did. **All**, **Handled** and **Apps** replace the old chips. Tap an app and the numbers and hours are about that app only. In a notification’s details, tap a rule’s name to open it.
- **Rules**: each rule shows what it does first and when second, so more rules fit on the screen. Suggestions and rules to clean up are one line that opens a list. **Ideas for more rules** stays available after your first rule. The rule menu has **Move to top**, **Move to bottom** and **Resume now**.
- **Settings**: at the top you see whether Hush works, then the update, then short groups. Tap a row to see its choices.
- Search shows only results, and Back closes it. A chosen chip has a tick.

**Nothing gets lost**
- Rules that hide, pin or add a snooze button used to remove the original even when Hush wasn’t allowed to show its own copy, so the notification was gone. Now the original stays, and Rules shows a card with **Allow**.
- Notifications that come back after a restart wait until Hush may show them.
- Switching History or **Put notifications back** off first brings back what was still waiting.
- A pinned chat, or one with a snooze button, shows its last messages instead of only the newest.
- **Undo** after cleaning up a rule puts it back in its old place in the list.

**Honest numbers**
- A notification that is handled later counts once, on every page. With History off, Hush says nothing is counted instead of showing 0.
- Rules only count as unused while Hush was able to run them.
- The test sound says why you hear nothing, importing asks first, and a failed export no longer says it was saved.
- An update that failed stays available with **Try again**.

## 0.7.1
- **Promotions rule**: open a new rule and tap **Start with promotions** (it’s also in the ideas when you have no rules yet). It looks for words that offers usually contain, in English and Dutch, and holds those notifications until 18:00. You can change the words, apps and action before you save, and **Test on History** shows what it would have caught.
- **Updating Hush no longer loses its copies**: Android removes Sticky, Secret, snooze-button and snoozed copies whenever Hush is updated. Hush now puts them back about a minute later, like after a restart.
- **Snooze**: a new message in a chat you snoozed shows up right away instead of staying hidden until the snooze ends.
- **After a restart**: held notifications that came due while the phone was off now come back with a sound, and media players and progress bars are no longer copied.
- **Privacy**: switching History off right away deletes the texts kept for after a restart. A “Remove from history” rule also covers those texts, and notifications that are handled again later. Old history is deleted after 14 days even when nothing new is saved.
- **What did my rules do?** no longer says a rule ran when it only wanted to, and “showing for” rules no longer get a wrong reason.
- **Search in History** finds words in any order, and the number found matches the list.
- **Rule editor**: “contains anything” stays chosen when the phone switches to dark mode.
- A set batch or snooze time stays right on the day the clock changes.

## 0.7.0
- **Test a rule on History**: the rule editor has a **Test on History** button. It shows which notifications of the last 14 days the rule would have caught, and for the others why not. Nothing happens to them.
- **What did my rules do?**: tap a notification in History to see, for each rule that looks at that app, whether it ran and what stopped it if it didn’t. Notifications from before this version don’t have everything needed (whether the screen was on, for example); Hush says so where that matters.
- **Search in History**: finds words in the app name, title or text, across all 14 days.
- **Notifications come back after a restart**: about a minute after the phone restarts, Hush puts back copies of notifications the apps don’t send again themselves. Batched and snoozed ones come back at their own time. A copy opens the app, not the exact message. The switch is in Settings, under **After a restart**, and is on by default.
- **Snooze until a set time**: the snooze button can now snooze until a time like 18:00, not only for 15 to 120 minutes.

## 0.6.1
- **Copy verification codes no longer blocks other rules**: it used to claim every notification, even ones without a code, so Dismiss, Batch, Secret and Sticky rules below it never ran on new notifications. Now it steps in only when there is a code.
- **Contains**: a word you typed is kept when you tap **Done** without tapping **+** first. It used to be dropped, which could leave a rule on “anything”.
- **Batch**: if an app removed a waiting notification itself (you read the chat on another device), the next message is batched again instead of coming straight through.
- **Rule editor**: turning the phone or a switch to dark mode no longer throws away your changes.
- **Privacy**: titles stay out of the log when History is off or a “Remove from history” rule matches, and such notifications also stay out of History when they come back from a batch or are handled later. **Clear history** clears the log too.
- **During a call** Hush stays quiet, like Android does. A rule with its own alert still vibrates. Apps with a ringtone-type sound no longer sound twice while Hush controls sounds.
- **Rules to clean up**: a rule you switch back on gets two fresh weeks before Hush suggests deleting it. Rules that matched but were beaten by a higher rule no longer count as used.
- **History**: the day chips and today’s counts move along when Hush stays open past midnight.

## 0.6.0
- **Run a rule on what’s already showing**: after you save a rule, Hush checks the notifications showing now. If any match, a message at the bottom says how many, with an **Apply** button. It never happens without that tap. The rule’s ⋮ menu has **Run on what’s showing** for later. This works for Dismiss, Batch, Snooze button, Secret and Sticky; sound actions can’t, because those notifications already made their sound.
- **History, any day**: pick 7 days, Today, Yesterday or any of the 14 days History keeps. **Handled only** shows just what a rule muted, dismissed, batched or hid; the counts at the top follow the day you pick.
- **Summary fix**: tapping an app no longer switches the top back to “All”. You now see a **‹ Summary** chip next to the app, back goes to Summary, and the list starts at the top.
- **Rules to clean up**: a card on the Rules page for a switched-on rule that hasn’t done anything in two weeks (**Delete**, **Switch off** or **Keep**), or a rule whose app isn’t on your phone anymore. Delete can be undone from the message at the bottom. Counting starts now for your existing rules, so the first “unused” cards can appear in two weeks. Settings → Rule suggestions switches these off too.

## 0.5.0
- **Update notification**: Hush checks GitHub in the background twice a day (only with a network) and sends one notification per new version: “Hush X is available. Tap to update.” Tapping it opens Settings → Updates. It has its own channel, **Updates**, so you can switch it off in Android’s settings. Your rules never mute or hide it, and with sound control on Hush plays its sound itself.
- **Pop-up when you open Hush**: when a new version is waiting, Hush asks “Update available” with the first lines of what’s new. **Update now** starts the download (or the one-time “Allow updates” step) and shows it in Settings → Updates. **Later** keeps quiet until the next version; the card on the Rules page stays.
- The update check is still the only thing Hush goes online for.

## 0.4.0
- **Updates from inside Hush**: Settings → Updates → **Check for updates** finds a new version on GitHub, downloads it, and hands it to Android to install over this one. Your rules and history stay, and the downloaded file is deleted afterwards, so nothing piles up in Downloads.
- The first time, Android asks once to **allow updates from Hush** (“Allow from this source”). Android may still show its own confirm screen; later updates can skip it.
- When a new version is waiting, the Rules page shows a small card that takes you to it. Hush checks quietly at most every 12 hours when you open it.
- Hush now has internet access, used only for this: asking GitHub for the newest version and downloading it. Your notifications, rules and history still never leave the phone.

## 0.3.1
- **Easier to read**: white text on the coloured cards now has enough contrast everywhere (the colours are a little deeper). The notification-access card and the rule editor’s sentence card gained the most.
- **Rule editor**: the top-left button is now ✕, and closing or going back after a change asks before throwing it away. The tappable parts of the sentence are easier to hit, and the notes under it are plain lines instead of a stack of cards. Saving a rule gives a short buzz; the sliders tick as they move.
- **Rules**: tap anywhere on a rule card to edit it. Each rule shows a small colour dot for its kind of action instead of a letter in a circle. Rules and suggestion cards slide into place when they move, appear or go away.
- **Loading**: History shows grey placeholder rows while it loads, instead of briefly saying there are no notifications; the counts show “–” until they’re known.
- Messages like “Backup saved” now show at the bottom of the screen instead of as a pop-up.
- Calmer Settings header; one corner style across the app; no white flash when Hush opens in dark mode.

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
