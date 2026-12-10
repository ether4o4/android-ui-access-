# ODCM preview voice conversation

Tap the companion mic once. Android sends the final recognized sentence automatically, ODCM speaks the reply with your selected voice, and listening resumes after the task and playback finish. Tap the mic again to end the voice session. The square Stop button stops both the task and voice. Closing the companion or switching the screen off ends voice.

Conversation is the default: "I had a rough day" or "Why is my phone slow?" should get a reply without phone actions. Clear requests such as "Open Settings" or "What is on my screen?" enable phone tools. Merely mentioning an app does not enable them. For typed requests, `/chat` forces conversation and `/task` explicitly requests phone control. Recent conversation stays available across voice turns.

There is no recording dialog covering the avatar or chat dropdown. Android still shows its microphone permission prompt (first use), privacy indicator, and a voice notification with a Stop action. Recognition prefers the on-device engine; if unavailable, the installed Android recognizer may use a network connection. The default TTS engine and model are bundled inside the APK; no separate voice app or runtime download is required. The cloud model still needs internet.

While waiting for a reply or hearing it, hold the companion mic or choose **Interrupt and listen** in the voice notification. ODCM discards queued speech, cancels the remaining work for that voice turn and reopens the mic. Device actions already completed take effect normally. Wait for the listening indicator before giving the next request.

During built-in voice playback, Android 12 or later can listen on device for the single word “wait” or the phrase “Hey ODCM, stop” when audio is routed to wired headphones, a wired headset or a USB headset. If the reply contains the control words, the matching shortcut is suppressed to reduce accidental interruptions. Spoken interruption needs the on-device recognizer. On speakers, Bluetooth, or with Android text-to-speech, use the mic hold or the notification. The interruption phrase only stops the current turn. The next final transcript is sent separately.

Three consecutive empty attempts during normal recognition end the session without model calls. Errors appear in the chat drawer and a toast. A mic indicator distinguishes listening, waiting, and speaking without opening the drawer.

## Phone acceptance check

1. Under **Companion overlay**, enable **Use built-in offline voice**. Turn on airplane mode and make sure Wi-Fi is off. Open **Choose voice**, pick Heart, Bella, Puck or Michael, then tap **Preview** to hear the same line in each voice. Pick **Speaking pace** to try Relaxed, Standard or Brisk. The defaults are Heart and Standard. Restore networking for the cloud agent. To use an installed Android voice, uncheck the built-in option and select the engine in **Android voice settings**.
2. In ODCM tap the mic, grant permission if needed, and say "I had a rough day." Stop talking. Verify one message is sent automatically, the reply is audible, and ODCM does not operate the phone.
3. After the reply, say "Can we just talk about it?" without tapping anything. Verify it sends, replies audibly again, and retains the conversational context. Then try "Why is my phone slow?" and confirm this remains a discussion. Separately say "Open Settings" to check that explicit phone control still works with accessibility enabled.
4. Open/close the chat dropdown during the conversation. Verify avatar, resizing and drag placement remain available.
5. Tap the mic to stop, then speak. Verify no transcript is sent. Repeat with the square Stop button and screen-off.
6. Test an error (missing provider key or unavailable voice) and verify there is a useful message rather than a silently stuck microphone.
7. Play a long reply on the speaker, hold the mic, and speak after the listening indicator returns. Repeat with the notification action while ODCM is still thinking. Confirm a late reply from the interrupted turn stays silent and a single new request is submitted.
8. Using built-in speech and wired headphones, say “wait” during a reply. After the mic reopens, give a fresh request. Repeat while removing the headphones and verify that ODCM’s own playback cannot interrupt the turn.

For bundled audio, `ODCMVoice` logs `recognizer_end_to_first_playback_frame_ms` when the recognizer supplies its speech-end callback, and `final_transcript_to_first_playback_frame_ms` when the playback head first advances. These times include overlapping processing stages. A phone recording can also capture the silence before Android declares speech finished and the output device’s acoustic delay.

For interruptions, `headset_speech_start_to_interrupt_ms` times the recognizer's speech-start callback to acceptance of the control phrase. `interrupt_to_output_stop_ms` times the accepted interruption to the return of the audio stop call. Bluetooth and speaker buffers can affect when silence is audible.

Unit tests cover voice selection, queue completion, cancellation, initialization errors and the hands-free controller. Android instrumentation tests check that each selected speaker produces distinct PCM from the same sentence and that playback drains through AudioTrack. Real Samsung voice latency, microphone recognition and audio quality still need a phone check.
