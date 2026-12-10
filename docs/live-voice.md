# ODCM preview voice conversation

Tap the companion mic once. Android sends the final recognized sentence automatically, ODCM speaks the reply with your selected voice, and listening resumes after the task and playback finish. Tap the mic again to end the voice session. The square Stop button stops both the task and voice. Closing the companion or switching the screen off ends voice.

Conversation is the default: "I had a rough day" or "Why is my phone slow?" should get a reply without phone actions. Clear requests such as "Open Settings" or "What is on my screen?" enable phone tools. Merely mentioning an app does not enable them. For typed requests, `/chat` forces conversation and `/task` explicitly requests phone control. Recent conversation stays available across voice turns.

There is no recording dialog covering the avatar or chat dropdown. Android still shows its microphone permission prompt (first use), privacy indicator, and a voice notification with a Stop action. Recognition prefers the on-device engine; if unavailable, the installed Android recognizer may use a network connection. The default TTS engine and model are bundled inside the APK; no separate voice app or runtime download is required. The cloud model still needs internet.

The microphone is paused during replies. This is automatic turn-taking, not simultaneous speaking and listening. Three consecutive empty recognition attempts end the session without model calls. Recognition, initialization, playback, and task waits are bounded. Errors appear in the chat drawer and a toast. A mic indicator distinguishes listening, waiting, and speaking without opening the drawer.

## Phone acceptance check

1. Under **Companion overlay**, enable **Use built-in offline voice**. Turn on airplane mode and make sure Wi-Fi is off. Open **Choose voice**, pick Heart, Bella, Puck or Michael, then tap **Preview** to hear the same line in each voice. Pick **Speaking pace** to try Relaxed, Standard or Brisk. The defaults are Heart and Standard. Restore networking for the cloud agent. To use an installed Android voice, uncheck the built-in option and select the engine in **Android voice settings**.
2. In ODCM tap the mic, grant permission if needed, and say "I had a rough day." Stop talking. Verify one message is sent automatically, the reply is audible, and ODCM does not operate the phone.
3. After the reply, say "Can we just talk about it?" without tapping anything. Verify it sends, replies audibly again, and retains the conversational context. Then try "Why is my phone slow?" and confirm this remains a discussion. Separately say "Open Settings" to check that explicit phone control still works with accessibility enabled.
4. Open/close the chat dropdown during the conversation. Verify avatar, resizing and drag placement remain available.
5. Tap the mic to stop, then speak. Verify no transcript is sent. Repeat with the square Stop button and screen-off.
6. Test an error (missing provider key or unavailable voice) and verify there is a useful message rather than a silently stuck microphone.

Unit tests cover voice selection, queue completion, cancellation, initialization errors and the hands-free controller. Android instrumentation tests check that each selected speaker produces distinct PCM from the same sentence and that playback drains through AudioTrack. Real Samsung voice latency, microphone recognition and audio quality still need a phone check.
