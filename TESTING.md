# Testing on a device

Unit and screenshot tests cover state, requests and layout on the JVM.
These checks need a real phone or tablet. Each line is the steps, then what
should happen. [PARITY.md](PARITY.md) notes the same checks beside the
behavior they belong to.

## Setup

1. Install the release APK from the latest `main` run under Actions (see
   the [README](README.md)) by opening it from Files. Uninstall first if a
   debug build or a build from before CI is installed, since those are
   signed with different keys.
2. Run a Fleet server the phone can reach. Use its HTTPS address, or an
   `http://` address on the local network or Tailscale (a private IP, a
   name without dots, or `.local`, `.lan`, `.home.arpa`, `.internal` or
   `.ts.net`). Add `/api` if Fleet is behind Fleet Web.
3. Open Fleet and sign in with the address and the server's admin token.
4. For notifications, install a UnifiedPush distributor such as
   [ntfy](https://f-droid.org/packages/io.heckel.ntfy/) or Sunup from
   F-Droid. Fleet only accepts public HTTPS push endpoints, so keep ntfy on
   its default `ntfy.sh` server or another public HTTPS server, and make
   sure Fleet can reach the internet.
5. Have a role that delegates to subagents, a role with `date` and `time`
   parameters, and a provider with an OAuth sign-in. Several checks below
   use them.

## Sign-in and session

- [ ] Sign in, force-stop Fleet in system settings and open it again. → It opens signed in, on the agent list.
- [ ] Sign in, reboot the phone, unlock it and open Fleet. → It opens signed in.
- [ ] On the sign-in form, enter a public `http://` address. → It is refused with a message; an `http://` address on the local network is accepted with a warning that the token is not encrypted.
- [ ] Submit a wrong token. → TalkBack (if on) reads the error once, and the token field shows it.
- [ ] On a fresh install, sign in to a server on the local network (a private IP or a `.lan` name) over Wi-Fi. → Android asks to allow Nearby devices first; allowing signs in. Deny instead. → It still tries, and then the address field says it couldn't reach the server and to allow Nearby devices in Fleet's app settings.
- [ ] Sign in to Fleet over Tailscale by its `100.x` address and deny Nearby devices. → It signs in anyway. By its `.ts.net` name. → No prompt.
- [ ] Signed in to a server on the Wi-Fi network, turn off Nearby devices in Fleet's app settings and reopen Fleet. → Once Fleet can't be reached, Android asks; allowing reconnects at once, with roles loading too, and denying shows the same advice.
- [ ] Sign in to an HTTPS server on the internet. → No Nearby devices prompt.

## Look and layout

- [ ] Set a wallpaper with strong colors, open Fleet, then change to a very different wallpaper. → The app's colors follow each wallpaper (Material You), in light and dark theme.
- [ ] Switch between light and dark theme with Fleet open. → Every screen switches without flashes or unreadable text.
- [ ] Use gesture navigation, then 3-button navigation, on the agent list, a chat with the keyboard up, Trace and Settings. → Content draws edge to edge behind the bars, nothing is hidden under the status bar, navigation bar or keyboard, and the list's last item scrolls clear of the floating toolbar.
- [ ] Turn on themed icons in the launcher. → Fleet's icon is tinted like the others.
- [ ] Long-press the launcher icon and tap **New agent**. Also drag the shortcut to the home screen and open it. → Each opens the new-agent page.
- [ ] Open Fleet on a tablet or an unfolded foldable, in landscape and portrait. → The list sits beside the agent; **Hide agent list** and **Show agent list** work, the button stays still while the list slides, and the choice is kept after reopening the app.
- [ ] Turn on high-contrast text and the highest contrast level, then look at the list, a chat and Trace with a keyboard. → Text is legible and focus rings stay visible.

## Back and predictive back

For each, swipe back slowly, cancel, then swipe again and complete. → The predictive animation previews the screen below, cancelling restores the screen, and completing goes back.

- [ ] On a phone: an agent back to the list, from the left edge and then the right. → The agent shrinks with rounded corners, toward the right from the left edge and in place from the right, following the finger a little up and down; the list behind shrinks with it, shifted well to the left and dimmed (much darker in the dark theme). Completing sends the agent on to the right as it fades quickly, while the list slides into place; nothing jumps at release, and a quick flick makes both dip a little smaller and bounce back. Cancelling settles both back square.
- [ ] Release back at different points: after a long, slow swipe; after a short swipe that barely moves; and with a quick flick from the edge. → Each time both screens carry on from where they were in one smooth, quick motion, never snapping to the end. The flick keeps its speed.
- [ ] Tap the top bar's back arrow on an agent, and with three-button navigation press back. → The agent leaves and the list settles in the same way as a completed swipe.
- [ ] Compare side by side with the system's own cross-activity back: in Settings, open a page (such as Network & internet → Internet) and swipe back slowly from each edge, then quickly, and cancel once; do the same from an agent in Fleet. → The shrink, the rounded corners, the screen behind waiting to the left and sliding in, the scrim, the vertical follow, the timing of the commit and the cancel all look and feel the same. Note anything that differs.
- [ ] On a tablet with the list showing, swipe back from an agent and from a subagent. → Only the agent's pane lifts, over the new-agent page (or the parent) shrunk and shifted left within the pane; the list stays put. Completing sends the pane on to the right as it fades, while the page below slides into place.
- [ ] Turn on **Remove animations**, then swipe back from an agent. → Nothing moves during the gesture, and back takes effect on release.
- [ ] Settings, Roles, a role page, Providers, a provider page, its Access page, Plugins and a plugin page.
- [ ] The new-agent page, its Options sheet and an option's page (such as a list), and a role page's Tools page, a tool's sheet and the system prompt reader. → Each closes back to what opened it.
- [ ] Open a page inside the role editor (Tools, then a tool). → Back returns step by step to the editor, and the editor's own “Discard changes?” only asks when leaving it.
- [ ] Edit a role and change something, then swipe back. → The animation starts and “Discard changes?” asks before leaving. Unchanged, it leaves at once.
- [ ] Edit a provider and change a field, then swipe back. → The animation shows the provider page and “Discard changes?” asks first. Same for **Add provider**, **Add plugin** and **Upgrade**. On **Review access** (and a plugin's review), back returns to the form with nothing lost, and the form's action reopens the review.
- [ ] Open the agent actions menu, turn it to **Snooze**, then open the role chooser and the snooze date and time pickers. → Back closes each (the menu at once, from either page), with the chooser sheet following the gesture.
- [ ] Open an image full size. → It shrinks with rounded corners, toward the right from the left edge and in place from the right, and moves on to the right as it fades on closing.
- [ ] Open a subagent's subagent through Trace (a call's **Subagents**, then a row), then go back until you reach the first agent. → Each step returns to the screen below: the list of the call's subagents, then the call's details as they were.
- [ ] On a phone, tap a Trace row of a call that created an agent, then **Subagents** in the details sheet. Swipe back slowly and cancel, then complete. → The sheet leaves with the parent as the call's subagents open. As you swipe, the parent shows set back under them with its sheet still open beneath it, dimmed with it; cancel and nothing of the parent stays over the list. On completing, the parent settles with the row selected and the sheet where it was, with no pop-in and no second opening. Expand and scroll the sheet first, and it comes back expanded and scrolled. Do the same on a tablet with the details pane.
- [ ] Open Trace from an agent's ⋮ menu (**Show trace**), then swipe back slowly, cancel, and swipe again to complete. → Trace only dims in place as you swipe, with no shrink, corners or scrim, and brightens on cancel; completing crossfades to chat without Trace brightening first. The next back leaves the agent.
- [ ] Choose Working, Snoozed or Settled, then swipe back the same way. → Only the rows dim; the bars and New agent stay as they are. Cancelling restores them, and completing crossfades to Ready.
- [ ] On a phone, tap a Trace row. → It highlights and its details open in a sheet partway up; drag it to full height and scroll inside. Swipe back slowly and cancel, then complete. → The sheet shrinks a little with the gesture, as Material's sheets do, and slides away on completing (from full height it first returns partway); Trace remains with nothing selected and back then returns to chat. With TalkBack, the sheet is announced by its title, the details behind it cannot be reached, and the scrim reads “Close sheet”.
- [ ] On a tablet in landscape, tap a Trace row, then another. → The details open in a third pane beside Trace and the list; the second row replaces them. Swipe back. → The pane shrinks and moves away from your finger's edge, and the next back returns to chat. In portrait (or a narrower window), the list steps aside while the pane shows, and **Show agent list** closes the details.
- [ ] Open a notification for an agent, then go back. → It returns to the list.

## Subagents

- [ ] Open an agent that has never delegated and its ⋮ menu. → No **Subagents**. Have it start a subagent while it stays open. → **Subagents** appears beside **Show trace** without reopening it.
- [ ] Open **Subagents** from an agent's ⋮ menu, swipe back slowly, cancel, then complete. → The agent shows behind it, set back, and returns. On a tablet only the pane moves, beside the list.
- [ ] With TalkBack, open **Subagents**. → “Subagents of <the agent’s title>” is spoken; each row reads its title, role, state and any stall reason as one item. Move by headings. → It reaches “Ended”, spoken as a heading, with the ended rows after it.
- [ ] Open **Subagents** on a phone and a tablet, at the default and the largest font size. → The bar says “Subagents” alone; the rows look like the agent list's, a working subagent's dot pulsing. With TalkBack, rename the agent from Fleet Web and focus the back arrow. → It says “Back to” the new title.
- [ ] Start an agent that runs a few subagents at once, open **Subagents** and watch the list. → Rows move between working and idle, and across the “Ended” heading to the top of the ended rows when their call finishes, sliding into place without the list jumping under your finger. Scroll so the last live row is at the top with the heading below it, and let a live row above it end. → The row at the top stays put. Scrolled to the top, new ones appear at the top; scrolled down, the rows in view stay put.
- [ ] On an agent with more than 100 live subagents, open **Subagents** and let every live row shown end. → The list never shows **Load more** alone above the ended rows' place: it reads on by itself and shows the older live ones, then the ended ones.
- [ ] Scroll down past a **Load more**, open a subagent, rotate the phone, then go back. → The list shows the same rows, at the same place, with the same pages loaded. Do the same after Fleet is killed in the background (Developer options → Don't keep activities, or `adb shell am kill org.halo.fleet`). → It reads the pages again and lands at the same place, with the same row at the top even if subagents started meanwhile.
- [ ] On a subagent that has subagents of its own, open ⋮. → **Subagents** is there too, and opens its own list.
- [ ] Turn on airplane mode, tap **Load more**, then turn it off and tap **Retry**. → “Could not load subagents.” shows under the rows with **Retry**, and the rows stay.
- [ ] With an agent with a few thousand subagents, tap **Load more** until thousands show, then fling up and down while some change state. → Scrolling stays smooth.
- [ ] Delete the agent from Fleet Web while its **Subagents** shows. → The screen closes with “This agent was deleted.”
- [ ] Open **Subagents** of an agent, open a subagent, then its **Subagents** and one of those. Delete the first agent from Fleet Web. → Every screen of the tree closes at once, back at the list, with “This agent was deleted.”
- [ ] Do the same after killing Fleet in the background with the innermost subagent showing (`adb shell am kill org.halo.fleet`) and returning to it. → Every screen of the tree still closes.
- [ ] With **Subagents** showing, turn on airplane mode for 20 s, then turn it off. → The connection status shows as it does over a conversation, then clears, and the rows catch up.
- [ ] Leave the app on the agent list while another agent runs hundreds of subagents. → Nothing in the list visibly churns: no flicker or jumps, scrolling stays smooth, and only that agent's own row changes as its state does.
- [ ] On an agent whose subagents keep changing, open **Subagents**, open a subagent, wait a minute, then go back. → The rows catch up within a moment, at the same place, without “Loading…” and with none shown twice.
- [ ] With **Subagents** open on such an agent, go to the home screen for a minute, then return. → Rows catch up without “Loading…”, and none shows twice.
- [ ] Have an agent's subagent stall, as with a role naming a missing tool, and open the agent. → The notice says “A subagent can’t continue.” with that subagent's reason. Fix the role and tap **Retry**. → The notice leaves. Break the role again and have the agent delegate again. → The notice returns, naming the subagent stalled now.
- [ ] With that notice showing, change the stalled subagent's reason without resuming it, as by renaming the missing tool in its role. → Within a minute, the notice gives the new reason.

### A call's subagents

These need a Fleet with halo-org/fleet#84, which counts the agents each call creates.

- [ ] Start an agent that delegates to several subagents one after another, open Trace and watch the delegating call's row. → “1 subagent”, then “2 subagents” and so on appear beside its status as each starts, without the row or the rows below moving. Once the call finishes the count stays.
- [ ] On an agent with thousands of subagents, open Trace. → It opens as quickly as on any agent, and nothing says it could not load subagents.
- [ ] Scroll Trace up until a call that created agents long ago loads. → Its row shows its count as soon as it appears.
- [ ] While an async call that starts subagents runs, look at **Running in background** at the end of Trace. → The call shows its count, and no agents are listed under it.
- [ ] Tap a call with a count, then the **Subagents** row in its details, which shows the same count. → The Subagents screen opens with “Subagents” alone in the bar, and under the bar a filled chip with a close icon naming the call as its Trace row does, cut short with “…” when long. The list, live and ended, has only that call's subagents; start another from the same call and it appears, while one from another call does not.
- [ ] On that screen, tap the chip. → It becomes the screen of all the agent's subagents, with no chip. Go back. → Trace, with the call's details open as they were.
- [ ] Open a call's subagents, swipe back slowly, cancel, then complete. → The details show behind, set back, and return as they were, on a phone (sheet) and a tablet (pane).
- [ ] With TalkBack, focus a call's row with a count, then its details' **Subagents** row, and open it. → The call's row reads “… · 3 subagents · …”, and **Subagents** reads as a button that shows the 3 subagents this call created. The screen is announced as “Subagents of <agent> created by <call>”, and the chip reads “Created by <call>”, a button that shows all subagents.
- [ ] With a keyboard, open a call's details, press Enter on **Subagents**, then go back. → Focus is on **Subagents** again.
- [ ] Open a call's subagents, then kill Fleet in the background (`adb shell am kill org.halo.fleet`) and return. → The screen reads its pages again and lands where it was, and the chip still names the call. Go back. → The agent opens in Trace at that call, with its details open.
- [ ] From a call's subagents, open an ended subagent. → It opens without a composer, its role at the bottom, from the first frame.
- [ ] At the largest font size and on a tablet, look at a call's row with a count, its details and its Subagents screen. → Nothing clips or overlaps, and the chip's close icon always shows.

## Composer and keyboard (IME)

- [ ] At the end of a long conversation, tap the composer. → The last message stays just above the keyboard as it rises, without a glide.
- [ ] Type a message with the on-screen keyboard and press send, in an agent and on the new-agent page. → The keyboard stays up and focus stays in the field.
- [ ] On a voice keyboard with separate Enter and Send keys, dictate a line, tap Enter, dictate another line and tap the keyboard's Send. → Enter adds a newline. Both lines send together once. Tap Send again with the field empty while the agent works. → The agent keeps working.
- [ ] While an agent works, with the keyboard up and down, hold send. → A tick is felt and the delivery menu opens just above send, on its right edge. Sliding onto each option highlights it with a light tick. Slide onto **Queue** and release; then hold again, release, and tap **Steer**.
- [ ] Open the delivery menu with the keyboard up and tap outside. → The menu closes and the keyboard stays.
- [ ] Type a long multi-line message. → The composer grows to eight lines, then scrolls, and the send button stays in reach.
- [ ] In the provider form, open a setting near the bottom, a saved secret and, on **Review access**, a directory. → Each dialog's field takes focus with the keyboard up and stays above it, and the error bar sits above the keyboard.
- [ ] In **Add provider**, choose a plugin, fill in the form and create the provider. → Its page opens, and back returns to Providers rather than to the choice of what to add.
- [ ] In the role editor, open Title, Description and the system prompt; in a new agent's Options, open a number and a multi-line option. → Each dialog's field takes focus with the keyboard up and stays above it; on the full-screen pages, the text and the end of a long JSON field stay above the keyboard.
- [ ] In a new agent's Options, change a number to something out of range and tap Cancel. → The row shows the old value. Type it again and tap OK. → The dialog stays open with the problem.
- [ ] On the sign-in form, press the keyboard's action key in the token field. → It signs in.
- [ ] On a phone, open the role chooser. → The keyboard stays down until the search field is tapped.
- [ ] In a role with `date` and `time` parameters, open each option and tap its calendar or clock button. → The Material date and time pickers open over the dialog and fill the field.

## Stashed messages

Use a server with the stash API except for the last check. Try chat and Trace.

- [ ] Start with an empty stash and a long role name. → No bookmark or separate queue button. Tap **Send** as usual. Hold it with another draft, slide onto **Stash**, release. → No turn starts. Only the bookmark and count appear beside the role. Tap it. → Only saved messages, newest first, no draft, add or reorder actions.
- [ ] Hold while idle, then while working. Try Shift+F10, the menu key, right-click and TalkBack actions. → **Send / Stash** or **Steer / Queue / Stash**. Alt+Enter queues only while working. Failed and unfinished uploads block submission until retried or removed.
- [ ] Stash a queued client message. → Its preview goes away and the count rises. Steering, tool messages in Trace, new agents and read-only subagents never offer that action.
- [ ] Expand rows with images, voice clips and videos in both lists. → Thumbnails open the gallery or audio player. Try **Edit**, change attachments, rotate, retry a failed upload, save, then edit and cancel. → Both return to the expanded row; closing the sheet reveals the previous draft with its files. **Remove** asks first.
- [ ] With a separate draft and files, release one with **Send now** while idle, then **Queue** and **Steer** while working. → Each appears once in its destination, the draft stays intact and the last release hides the bookmark.
- [ ] Lose connectivity during a stash, edit or transfer; reconnect and retry. Delete or release on another client while offline. → No duplicate, stale resurrection or lost draft. Race a queued transfer against consumption. → Only one destination wins.
- [ ] Use a server returning 404 or 405 for the stash read. → No bookmark or Stash actions. Sending, steering, queue previews, Alt+Enter and holding Send to queue still work.
- [ ] After an unconfirmed stash, reconnect to a server without stash support. Try a normal send and choose **Forget request**, then send. → The earlier draft is kept; the new send works. Check the stash for a possible prior success before retrying it on a supported server.

## Queued messages

These need a Fleet with halo-org/fleet#95.

- [ ] While an agent works, queue three messages, then tap the middle line above the composer. → The queue opens as a sheet with that message whole, **Edit**, **Remove** and up and down arrows. Press another message, then release. → The whole row highlights, including the handle, and it opens in place of the first.
- [ ] In the queue, drag a message by its handle (⠿) above another, slowly, then quickly past several. → A tick as it lifts, a light tick for each message it passes, and the others slide aside. The lifted row is solid with no dark frame, even on release. Dropped, it stays, and the lines above the composer and Fleet Web show the new order without jumping back.
- [ ] Queue more messages than fit, and hold one near the queue's top and bottom edges. → The queue scrolls under it.
- [ ] Leave unsent text and an image in the draft. Open a queued message with images and tap **Edit**. → The sheet closes, the composer reads “Edit queued message” and focuses its text above the keyboard. Change the text and save. → The line shows the new text with the same images; the draft returns untouched.
- [ ] Edit again. Remove an image, add one from Photos and take one with Camera. → Save waits for uploads. Rotate the phone. → The edit stays. Cancel or go back. → The queued message and draft are unchanged. Repeat and save. → Only the queued message changes, including its images.
- [ ] While editing, attach an image in airplane mode. → Its tile offers Retry and Save stays disabled. Reconnect, retry and save. → The queued message has the new image once.
- [ ] Remove a message and confirm. → It dims and then leaves.
- [ ] Turn on airplane mode and move a message. → It moves at once; after a while it goes back with “Could not confirm the move.” and **Retry**. Turn airplane mode off and tap **Retry**. → It moves once.
- [ ] Open a queued message's edit and let the agent's turn end, so the message is sent. → The edit closes and the message shows in the conversation.
- [ ] With TalkBack, explore the lines above the composer and the queue. → Lines read “Queued: …”; in the queue, the actions **Move up** and **Move down** move a message, and the handle is skipped.
- [ ] With a keyboard, focus a line above the composer and press Alt+Down, then Alt+Up past the top of the stack. → It moves one place each time and stays in view.
- [ ] Open a subagent that has queued messages, and tap one. → The queue opens with no actions or handles, saying a subagent's queued messages can't be changed.
- [ ] Against a Fleet without halo-org/fleet#95, move a queued message. → “This version of Fleet can’t reorder queued messages.” and the queue stays as it was.
- [ ] On a tablet, tap a line. → The queue opens as a dialog.

## Messages from background tasks

- [ ] Have a tool send messages to its own agent. → Chat and the queue above the composer show none of them. The agent's replies still appear. In Trace, a queued message has a dot rather than a clock and offers the usual actions. Once consumed, its row names the call and its details lead to the call.
- [ ] Play audio a tool returned, then have tools end two turns in a row. → Playback continues. Chat keeps the agent's updates and media in place without a marker or fold, even as the next reply streams. Once the reply completes, open the fold to see the earlier updates together. Trace shows both **Ended at tool’s request** boundaries.
- [ ] Queue two messages ahead of a tool's message. Move the first below the second in chat, then open Trace. → Both still come before the tool's message. Move the tool's message between them in Trace. Return to chat. → Only your two messages show, in their new order.

## Images, audio and video

- [ ] With the keyboard open, tap **Attach media**. → The menu opens above it. Back closes just the menu. Camera actions appear only if an app handles them.
- [ ] Choose **Photos and videos**. → The system picker accepts a photo and a video together without a storage permission prompt.
- [ ] Choose **Take photo** or **Record video**. → The camera app opens without Fleet asking for camera or microphone permission. Keep the result. → It uploads, not to the gallery. Cancel instead. → Nothing is attached. Repeat with Fleet killed while the camera is open (`adb shell am kill org.halo.fleet`). → The result returns to the same draft.
- [ ] Choose **Browse files** and add WAV, MP3 and M4A files (including an M4A from Downloads). Also try sharing audio and video to Fleet and to a Ready agent, pasting and dropping. → Tiles upload without sending. Try an unsupported file or a total over 40 MiB. → The error explains the limit.
- [ ] Preview an uploaded clip, restart and send the mixed draft with no text. Queue another, then edit it to replace a clip. → File names, types and order survive; the normal draft stays separate.
- [ ] Send a portrait MP4, two videos together, then five photos and videos interleaved. → Video frames have a centered play button in the draft, chat and expanded Trace. Tap the fourth tile, swipe to the fifth, then swipe back. → The viewer follows attachment order; a tapped video plays, but swiping stops it and never starts another. Rotate while playing and try Save and predictive back. Check TalkBack announces each tile’s type and position.
- [ ] Tap a lone video, a video in a collage and a ready video in the draft. → All play directly in the same full-screen viewer. Only the draft omits Save. The controls fade while playing. Tap the picture to show or hide them. Try a one-second clip, then a minute-long one. → Only the longer one has skip buttons. Try both and change speed. Drag the slider slowly. → The time previews the new position without turning the page or hiding the controls. Release to seek. Go back while a video plays. → Playback stops, and the thumbnail stays in place.
- [ ] Play audio inline, pause it, drag the handle and resume. → Only the played part waves while playing. The track is straight during pause, buffering and seeking, and when Android removes animations. Video always has a straight track. Both have the same vertical handle.
- [ ] Play audio, then video in chat and in expanded Trace output. → No autoplay; starting another clip stops the first. Watch both timelines at 0.5×, 1× and 2×. → The handle stays centered and moves smoothly without jumping at each second. Scroll the playing audio offscreen and back. Rotate while playing a video in full screen. → Playback continues. Background Fleet or disconnect headphones. → Playback pauses. Save the original to Files on a slow connection, scroll away and open it. Interrupt a save. → No partial file remains. Try an unavailable clip. → Retry and save are still accessible.
- [ ] Paste a copied image into the composer, and insert a GIF from the keyboard. → Each becomes a tile that uploads.
- [ ] On a tablet, drag an image from Files onto the composer. → It becomes a tile.
- [ ] Share an image from Photos or Files to Fleet. → The new-agent page opens with the image attached.
- [ ] Share a link from the browser to Fleet. → The new-agent page opens with the link in the draft, after anything already typed there.
- [ ] Let two agents finish, then share a link and then an image. → The share sheet offers both agents by title, with Fleet's chat icon. Choosing one opens it with the link in its draft or the image attached, unsent.
- [ ] With Fleet open on another agent, go home, share a link from the browser to a waiting agent in the share sheet. → Fleet opens on that agent with the link in its draft, and recents shows one Fleet. Go back. → The agent list. Back again leaves Fleet.
- [ ] In airplane mode, share an image from Photos to Fleet, then long-press Fleet's icon and tap **New agent**, turn airplane mode off and retry the image's tile. → It uploads.
- [ ] With Fleet open on an agent, go home, long-press Fleet's icon and tap **New agent**, then an agent. → Each opens that page, not the agent list.
- [ ] Long-press Fleet's launcher icon. → **New agent**, then up to three agents in Ready's order, pinned agents first. Settle one, here or in Fleet Web, and open Fleet. → It leaves the menu and the share sheet.
- [ ] Drag a waiting agent from the launcher's menu to the home screen, then delete the agent. → The home screen shortcut greys out and says the agent was deleted.
- [ ] Sign out. → No agent shows in the launcher's menu or the share sheet.
- [ ] Send an animated GIF. → It plays in chat, in Trace and full size.
- [ ] Open an image in chat, pinch and pan it, and double-tap in and out. → It zooms around the fingers and never pans past its edges.
- [ ] Attach an image in airplane mode, then turn the network back on and retry the tile. → The tile says it failed, and uploads on retry.

## Streaming and scrolling

- [ ] Watch a long reply stream in at the end of a chat. → Scrolling stays smooth, the view follows the end, and nothing above it jumps.
- [ ] Scroll up while a reply streams. → The view stays where you left it, and the jump-to-latest button appears.
- [ ] Watch a reply arrive at the end of a chat. → It rises a few pixels into place.
- [ ] Watch a long reply stream in word by word at the end of a chat. → Each new line slides up into view rather than jumping, and the view keeps up without lagging far behind.
- [ ] While a reply streams, send a steering message and watch the same paragraph gain lines. Try a short chat and one that fills the screen. → The bubble slides down smoothly while there is room, then stays steady above the composer as the chat follows new lines. Scrolling up still stops following.
- [ ] Ask for a reply with bold text, inline code, links, a list, a table and a code block, and watch it stream. → New words fade in where they land rather than popping in, and new blocks and list items fade in whole. No `**`, backticks or link addresses flash at the end, no line turns briefly into a heading, and the table forms from its header row rather than showing pipes first. Scrolling stays smooth while it streams.
- [ ] With a provider that streams in large chunks, watch several turns that write commentary between tool calls, at the end of a long chat. → Each message makes its room with a glide and fades in, never jumping into place or appearing at once, and “Working…” below it glides in too.
- [ ] Ask for replies with and without web searches, and watch each finish several times. → The streamed text turns into the finished reply in place, without vanishing, “Working…” or fading back in.
- [ ] Ask for work that takes several tool calls, with the agent writing between them, and watch to the end, once with a short final reply and once with a long one. → Each message shows while it works. When the final reply finishes, the messages before it fade into “N earlier messages” above it, and the reply does not move. Tap the line: they open beside a quiet rule, and tap again to close them.
- [ ] Do the same, but scroll back to one of the earlier messages before the final reply finishes. → That message stays in place and nothing folds. Scroll to the end and send another message: the earlier turn folds.
- [ ] Ask for something that makes the agent search the web a few times and comment between searches, such as following three searches in a row. → While it works, each comment shows as a message of its own, with “Working…” under it while the next search runs. When it finishes, they fade out without blinking and fold into “N earlier messages” above the answer, the line fading in once they have gone. The count matches the messages it opens, and the answer does not jump. In a chat a little taller than the screen, the answer rises as the fold closes, with no pause and no drop of what is above first. With a provider that sends the answer in large chunks, so that it lands whole as the fold forms, it rises into view as the fold closes, nothing drops or jumps back, and the latest button does not flash.
- [ ] Stop a turn while the agent writes between tool calls. → Its messages stay, with “Interrupted” below them. Send another message: once the agent takes it, they fold into “N earlier messages” above “Interrupted”, as a finished turn's do.
- [ ] Open a fold with a tap, then close it with another. → It grows from its line as the messages fade in, and the reply below slides down. Closing it shrinks it back under its line as they fade, and the line stays where it was.
- [ ] Open Trace while a tool's arguments stream, tap the row to open its details, select part of the text, and let more arrive. → The selection stays.
- [ ] Open a large tool result in Trace. → It shows on demand without a hitch.
- [ ] Drag past the top and bottom of the agent list, a chat and Trace. → Each stretches on its own; nothing refreshes or moves the screen around it.

## Moving between agents

- [ ] Open four agents in turn from the list, then go back and forth between them quickly. → Each opens at once with its conversation and place, without “Loading…” or a blank flash.
- [ ] Open agent A, then B, and send A a message from Fleet Web. Go back to A. → The message and its answer are already there.
- [ ] With an agent open, go to the home screen for a minute, then return. → The conversation catches up without reloading, and nothing shows twice.
- [ ] Turn on airplane mode, switch between two cached agents, then turn it off. → Both show their content offline; once back, the pill clears and both catch up.
- [ ] Leave an agent cached for longer than Fleet keeps update history (or restart an in-memory Fleet), then open it. → It shows what it had at once, then reloads to the current conversation without a blank flash.

## Motion, animations and haptics

- [ ] Open and close the agent actions menu on a phone and a tablet, turn it to **Snooze** and back, and open **Rename…**. → Each moves quickly and smoothly with Material's motion, without stutter; the menu stays anchored to ⋮ as it turns.
- [ ] Long-press an agent row near the top and near the bottom of the list. → A tick is felt and the actions menu opens at the finger, below it or above it where there is no room, with no sheet. Choose **Snooze**, then **For an hour**. → The menu closes and the agent leaves Ready.
- [ ] Open an agent's ⋮ menu and turn it to **Snooze** and back five or six times, at your own pace. → Every turn fades the new page in, not only the first; the menu's top and right edges stay put under ⋮.
- [ ] Long-press a row in the lower third of the list, where the menu opens above the finger, and choose **Snooze**, then go back. Do the same with the keyboard up. → The menu's bottom edge stays above the finger on both pages, nothing jumps below it, and the whole menu stays on screen. Tapping the empty space above the shorter snooze choices closes the menu.
- [ ] Drag the role chooser sheet down slowly. → Released before a third it settles back, past a third it closes. A quick flick on its handle or title closes it from anywhere.
- [ ] Open the role chooser with a role far down the list selected, so it opens scrolled, and flick down hard on the list once. → The list scrolls to its top and stops there with the sheet still open and steady; a second flick from the top closes it. Do the same in a Trace row's details, a role page's tool sheet and the new-agent Options sheet with enough rows to scroll. → Each stops at the top first, and feels like the system's sheets.
- [ ] On a phone, open Settings from the list, then Roles and a role, and go back with the back button (3-button navigation or a keyboard's Escape). → Each new screen slides a little in from the right as the old one slides left, the old one fading out before the new one fades in. Back moves as a completed back swipe does: the page shrinks a little, moves right and fades as the one below settles into place from slightly smaller. Nothing shows through twice. In a right-to-left language the directions swap.
- [ ] Open an agent from the list, then tap its role chip. On a tablet with the list showing, do the same. → The role page comes forward along the same axis; on the tablet only the pane moves and the list stays still.
- [ ] Switch the list between Ready, Working, Snoozed and Settled. → The rows crossfade quickly in place, without growing or sliding, while the top bar, navigation bar and New agent stay still, and the new section opens at its top. Do the same with an agent's ⋮ **Show trace** and **Show chat**; the composer stays still and the same event stays in view.
- [ ] On a tablet with the list showing, open one agent and then another from the list, then open Settings. → The pane fades through to each; it does not slide.
- [ ] Swipe back from an agent, completing it. → The gesture's own animation plays out, and the list appears without a second slide or fade after it.
- [ ] Turn on **Remove animations** in accessibility settings, then open sheets, menus, an agent, a GIF and Settings, switch sections and show Trace. → Things appear without movement, and GIFs hold their first frame.
- [ ] Toggle **Notify when agents finish**, long-press an agent reply, and send a message. → A tick is felt for each.
- [ ] Press and hold an agent row, a Trace row and send. → Each shows a ripple, and send squares its corners while held.
- [ ] Tap a button. → No focus ring. Press Tab on a keyboard. → A focus ring shows.

## TalkBack and font size

- [ ] With TalkBack on, turn on airplane mode until the connection status shows, then turn it off. → TalkBack says “Reconnected” once.
- [ ] With TalkBack, lose the network, send to a stalled agent, attach an image and submit a bad token. → Each is announced once.
- [ ] With TalkBack, open Settings and an agent. → Each screen's name is spoken as it opens.
- [ ] With TalkBack, put focus on a running tool row in Trace and let it finish. → Focus stays on that row.
- [ ] With TalkBack, explore the agent list, a chat, Trace, the composer and Settings. → Every control has a label, and rows read as one item.
- [ ] With TalkBack, open an agent's ⋮ (“Agent actions, Collapsed”), choose **Snooze**, then use the row's **Agent actions** action in the list. → The menu's items are read; on the Snooze page the first row reads “Back, Snooze” and returns to the main items; the row's menu opens at its end.
- [ ] With TalkBack, on the new-agent page, focus the role and Options chips, then send with a required option missing. → They read “Change role: <title>” and “Options, 2 set” or “A required option is missing”; the sheet opens and the problem is read. On a role page, the New agent button reads “New agent with this role”.
- [ ] Set font size to the largest (200%) and display size to large. → The list, a chat, Trace, the composer, the new-agent page and its Options, a role page and the role editor and Settings stay usable; text wraps rather than clipping, and nothing overlaps.

## Hardware keyboard

- [ ] On a phone with a keyboard, open an agent from the list with Enter. → Its back button is focused. Go back. → The agent's row is focused.
- [ ] On a tablet, press Ctrl+B twice. → The list hides and returns. On a phone in an agent, Ctrl+B shows the list and again returns to the agent.
- [ ] Press Ctrl+N and Ctrl+Shift+O. → Each opens the new-agent page. Open **Rename…** and press Ctrl+Shift+O. → Nothing happens behind the dialog.
- [ ] Press Meta+/. → The system's shortcut helper lists Fleet's shortcuts.
- [ ] On a phone, open an agent's actions and press Escape twice. → The menu closes, then the agent returns to the list.
- [ ] On a phone, press Tab repeatedly on the agent list. → Focus cycles through the list's controls only.
- [ ] While an agent works, right-click send with a mouse, then focus send and press the menu key and Shift+F10. → Each opens the delivery menu. Escape closes it, with focus back in the field.
- [ ] On a tablet, open the agent actions with Enter and choose **Pin** with Enter. → The menu closes and the actions button is focused. Open it again, move to **Snooze** and press Right. → **For an hour** is focused; Left returns to **Snooze**.
- [ ] Focus an agent row and hold Enter. → The actions menu opens at the row's end on its first item; Escape closes it with focus back on the row.
- [ ] With a mouse or trackpad, right-click an agent row, a finished reply, and send while an agent works and while it is idle. → The row's actions open at the pointer without opening the agent, the reply's **Copy** and **Select text** open at the pointer, and send's delivery menu opens; idle send neither sends nor interrupts. No tick is felt. Right-click selected text in the composer and in your own message. → The system's text menu still opens.
- [ ] Focus an agent row and press the menu key, then Shift+F10. → Each opens the actions menu at the row's end.
- [ ] Open a role low in the role list with Enter, press Escape. → The list is back where it was with that role focused. Same for a provider in Providers, the Plugins row and a plugin in Plugins.
- [ ] On the new-agent page with a keyboard, send with a required option missing. → The Options sheet opens with the row at fault focused; Enter opens its editor with the field focused.
- [ ] Focus a running call's **Show call** in Trace, let the call finish, then press Tab. → Focus continues from the next call or the top bar.
- [ ] Start a resource sign-in on a provider page with Enter. → **Open sign-in page** is focused.

## Skills

- [ ] Open Settings on a Fleet with skills, then on one without. → **Skills** shows between Roles and Providers only on the first.
- [ ] Open Skills, a skill, a file and the editor, and swipe back slowly from each, cancel, then complete. → Each previews the page below; the editor asks “Discard changes?” only after an edit.
- [ ] On a skill's page, tap **Upload files** and pick several files from Files, Downloads and a cloud provider. → The system picker opens without a storage permission; each file is a row with its name as the path; change one path and upload. → The page lists them at the paths given.
- [ ] Tap **Import from zip** and pick a zip made on macOS (with `__MACOSX`) and one made on Android. → Each opens the new skill; an encrypted zip and a zip64 one are refused before anything is written.
- [ ] Open a PNG, a JPEG, an animated GIF, a WebP and a large text file of a skill. → Images show (GIFs still), and long text scrolls smoothly without a pause on opening.
- [ ] Edit `SKILL.md` with the keyboard up, then save. → The text stays above the keyboard and the page shows the new instructions.
- [ ] Turn on airplane mode, save an edit, then turn it off and tap **Retry save**. → It saves once; the file is not duplicated or saved twice.

## Usage

- [ ] Open Settings on a Fleet that records usage, then on one without. → **Usage** shows after Providers only on the first.
- [ ] Open Usage and swipe back slowly, cancel, then complete. → The gesture previews Settings below, as the other Settings pages do.
- [ ] Tap a bar, then tap it again. → Its figures show beside it with a light tick, the other bars dim, and the same bar stands out in the cache trend; the second tap puts them away. Tap anywhere else on the page with a bar shown. → It goes away.
- [ ] Slide a finger sideways across the Day and Month charts, and press and hold a bar and then move. → The figures follow the finger bar by bar, even the thin ones, with a light tick for each. Start a slide up or down on the chart. → The page scrolls and no bar is chosen.
- [ ] Choose a model, change the period, then tap its chip. → Everything shows that model's roles under “Roles using …”, the page returns to the total, the choice stays through the period change, and the chip returns to models.
- [ ] Tap the total. → Every figure is exact, the selected bar's too; tap again for short figures.
- [ ] Pull the page down, once from the total and once from the chart. → The loading indicator shows under the top bar until the figures return, and the page does not dim. Slide sideways on the chart. → Bars follow the finger and nothing refreshes.
- [ ] Open Usage, go back, turn on airplane mode and open it again. → The figures read last show at once and stay, without dimming or an error.
- [ ] With a wallpaper of each color family (green, blue, red, yellow), look at Usage in light and dark. → The six series stay easy to tell apart and sit well with the page's colors.
- [ ] Turn on airplane mode and change the period. → The old figures dim with “Loading…” after half a second, then “Could not load usage.” with Fleet's reason and **Retry**.
- [ ] On a Fleet whose only usage was two days ago, switch Week → Day → Week. → The caption and total stay in place; without usage, “No usage” and its explanation show with nothing below, and the chart and list return without a flash.
- [ ] Watch Fleet's log while Usage is open for a minute, then turn the phone. → Fleet is asked only on opening, on a new period and on **Refresh**; turning the phone reads nothing.
- [ ] With TalkBack, explore Usage. → The total, the chart's summary, each bar (the last one “so far”), the cache trend and each model or role are read sensibly; the periods and Model and Role are radio buttons; double-tapping a bar shows its figures. On a period without usage, the caption, “No usage” and its explanation are read, with no chart.
- [ ] Turn on the system's 24-hour time, then open Day. → The hours and the selected hour read 18:00 rather than 6 PM.
- [ ] Set font size and display size to the largest on a small phone, and look at each period with a bar selected and exact figures. → Nothing is clipped or overlaps; the periods make two rows and the figures move under long names.
- [ ] Open Usage in landscape, and on a tablet beside the agent list. → The page keeps to its column and the chart fills it.
- [ ] On a tablet with a mouse, point at the bars, and with a keyboard, Tab to the chart and press the arrow keys. → The bar pointed at or focused shows its figures.
- [ ] Turn on **Remove animations** and change the period. → The bars appear without growing.

## Writes on a bad network

- [ ] In airplane mode, rename an agent and tap outside the dialog while it says “Saving…”. → It stays open until the save settles.
- [ ] Start a role save offline, then try to tap and Tab into the editor's rows. → Nothing opens until it settles.

## Notifications (UnifiedPush)

- [ ] On a fresh install, open Settings. → No permission prompt. Turn on **Notify when agents finish**. → The system asks for notification permission then.
- [ ] With no distributor installed, turn notifications on. → Settings says a UnifiedPush app is needed.
- [ ] With two distributors installed (ntfy and Sunup), turn notifications on. → The system asks which to use, and the switch stays on after choosing.
- [ ] With a distributor, turn notifications on, send a message and put Fleet in the background until the agent finishes. → A notification arrives with the agent's title and reply.
- [ ] Tap a notification with Fleet closed, and again with it open on another screen. → Each opens the agent, and back returns to the list.
- [ ] Share a link from the browser to Fleet, go home, then tap an agent's notification. → Fleet opens on that agent.
- [ ] Turn notifications off and let an agent finish in the background. → No notification arrives.
- [ ] On the lock screen, tap **Reply** on an agent's notification. → The phone asks to unlock first. Write a reply and send. → The notification closes, and opening the agent shows the reply, after the turn if the agent was working.
- [ ] Turn on airplane mode and reply from a notification. → Within ten seconds it says it couldn't confirm the reply, with the text kept and **Retry**. Turn airplane mode off and tap **Retry**. → The reply arrives once.
- [ ] Reply from a notification, and before it is sent let the agent finish again. → The newer notification stays.
- [ ] With notifications showing, sign out. → They close.
- [ ] Delete Fleet's VAPID key (the `notifications` directory beside `fleet.db`), restart Fleet, and reopen the app after an hour or more. → Notifications still arrive.

## Provider sign-in (OAuth)

- [ ] Start an OAuth sign-in on a provider page. → The default browser opens at the provider's page; no in-app browser.
- [ ] Finish a loopback sign-in in the browser, copy the failed page's address and return to Fleet. → The paste field fills, after the system's paste notice. **Finish sign-in** connects the provider.
- [ ] Start another sign-in, then share the failed page's address from the browser to **Finish sign-in**. → The provider's page opens with the address filled.

## Message ruler

- [ ] Open a long chat at the latest message. → No grip or down arrow. Check that the top menu has no search action. Press Ctrl+K. Close it. Scroll up a little. → Search, the grip and the down arrow appear together.
- [ ] With one user message and a long reply, open the grip. → Two messages in **All**. Select **You**. → A single centered mark, both arrows disabled. Search and **Jump** still work. Dragging does not tick.
- [ ] Try two to five messages from both authors. → One compact centered mark per message. Each previews the right message whether you tap it or drag from the grip. In a long chat, the marks stop getting denser but the arrows still step by one message.
- [ ] Tap the grip. Start a back gesture, cancel, then repeat and finish it. → One shadow follows the panel as it shrinks and expands. Cancel keeps the selection. Completing Back or tapping outside closes the panel without moving chat.
- [ ] Focus an unsent draft with the keyboard open. Tap the magnifier. → The draft stays visible. Type a word near the end of a long message. → The preview highlights the passage, not just the opening. The arrows visit matches and wrap. With no matches, the ruler is still usable.
- [ ] With no query, choose **All**, **You** and **Agent**. → Only the selected messages appear as you scrub, with no counts. Search a phrase both authors used, switch authors, then clear. → The query survives switching and the filter survives clearing. Match arrows skip nonmatches; message arrows do not.
- [ ] Search **Agent** for folded commentary, including a second reply from the same response. → **Jump** opens the group at that exact reply. Paging in either direction keeps it visible.
- [ ] With unloaded history, disconnect before opening the agent's ruler. → No partial results. Enter a query, reconnect and tap **Retry**. The same query searches the entire conversation with the selected filter.
- [ ] With all history loaded, disconnect. → All three filters still browse and search the full conversation.
- [ ] Scroll up until older history loads. → The grip stays still, including when the spinner disappears. Tap it. The ruler opens at the current message. Jump across unloaded history and check again.
- [ ] With the grip showing, go back to the agent list. → The grip leaves with the chat. No standalone down arrow flashes during the transition.
- [ ] With touch feedback enabled, drag the ruler, tap a step arrow and hold it. → A tick at each change, coalesced during very fast scrubbing. Start on the grip and then on the expanded ruler, dragging to the same spot. → Same preview. Scrolling the chat, opening and cancelling are quiet. Disable touch feedback and repeat. → No ticks.
- [ ] With the index, drag close to the right edge. Tap, then hold an arrow at the end of the ruler. → The preview stays visible. A tap moves one message and a hold repeats until release or the last message. The arrows around the match count skip nonmatches. Releasing the ruler only previews; **Jump** jumps. Try this at large font sizes, with TalkBack and with the keyboard open.
- [ ] Change the wallpaper palette and switch between light and dark themes. → Match ticks and preview highlights follow the theme. Matches remain taller and thicker than ordinary ticks, the selection stays hollow, and the count is legible.
- [ ] Jump outside the loaded chat. Scroll up and down through several pages. → Normal chat, no paging or return controls. The draft stays put. Back leaves the chat. The down arrow or sending a draft takes you to the latest message. New replies appear exactly once.
- [ ] Cancel a scrub, switch to Trace, background the app or delete the agent from Web during a slow lookup. → No late result takes over. Disconnect during a jump, then reconnect and retry.
