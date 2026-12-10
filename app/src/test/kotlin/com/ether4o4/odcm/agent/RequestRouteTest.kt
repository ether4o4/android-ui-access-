package com.ether4o4.odcm.agent

import com.ether4o4.odcm.core.AppCatalog
import org.junit.Assert.*
import org.junit.Test

class RequestRouteTest {
    @Test fun ordinaryConversationDoesNotBecomeWorkEvenWhenItMentionsAppsOrActions() {
        val messages = listOf(
            "I had a rough day", "Let's just talk", "I'm thinking about my projects",
            "Do you like music?", "That reminds me of yesterday", "Yes", "Tell me more",
            "The conversation still isn't quite there", "I want to talk about my phone",
            "Why is my phone slow?", "Tell me about this app", "How do I open Settings?",
            "Can you explain how to send a message?", "I wish this app worked better",
            "I don't want you to start working on something", "Don't open Notes",
            "Please don't open Notes", "Could you please not delete anything?",
            "If I said open Notes, what would happen?", "Imagine tapping that button",
            "\"Open Notes\" is an example command", "Send me a joke", "Write a poem",
            "My screen is cracked", "I can open up to you", "Help me understand notifications",
            "Can you open up to me?", "Let's go back to what you said", "Call me Alex",
            "/chat open Notes", "  /chat go home", "/deep think about my idea",
        )
        for (message in messages) assertFalse("Must stay conversational: $message", RequestRoute.phone(message))
    }

    @Test fun spokenGmailRequestsResolveToTheInstalledPackageLocally() {
        val gmail = AppCatalog.App("com.google.android.gm", "Gmail")
        val catalog = AppCatalog(listOf(gmail))
        val requests = listOf(
            "Open Gmail.", "Can you open Gmail?", "Hey ODCM, could you please launch G mail?",
            "Please, open up the Gmail app for me.", "Open my Gmail on my phone, please!",
        )
        for (request in requests) {
            assertTrue(request, RequestRoute.phone(request))
            assertEquals(request, "open_app" to mapOf("name" to gmail.packageName), RequestRoute.local(request, catalog))
        }
    }

    @Test fun politeNavigationUsesTheSameLocalActionAsAnExactCommand() {
        val catalog = AppCatalog(emptyList())
        val commands = mapOf(
            "Could you please go home?" to "home",
            "Hey ODCM, go to the home screen, please!" to "home",
            "Can you go back to the previous screen?" to "back",
            "Please go back one screen." to "back",
            "Go back!" to "back",
            "Please show me my recent apps." to "recents",
            "Show me the notifications, please." to "notifications",
            "Could you open quick settings?" to "quick_settings",
            "/task will you show me the quick settings?" to "quick_settings",
        )
        for ((request, action) in commands) {
            assertTrue(request, RequestRoute.phone(request))
            assertEquals(request, action to emptyMap<String, Any?>(), RequestRoute.local(request, catalog))
        }
    }

    @Test fun navigationRequiresOneCompleteRequestAndRespectsExplicitChat() {
        val catalog = AppCatalog(emptyList())
        val conversational = listOf(
            "If I said 'go home', what would happen?", "Can you go back to our conversation?",
            "Please don't go home.", "\"Go home\"", "Could you explain how to open quick settings?",
            "/chat could you go home?", " /CHAT\tgo home!",
        )
        for (request in conversational) {
            assertFalse(request, RequestRoute.phone(request))
            assertNull(request, RequestRoute.local(request, catalog))
        }
        for (request in listOf("Go home and open settings", "Go back if Gmail is open", "Show my notifications from Gmail",
            "Can you go back?", "Let's go back", "Would you go back, please?")) {
            assertNull(request, RequestRoute.local(request, catalog))
        }
    }

    @Test fun chatComplexOrAmbiguousRequestsNeverTriggerASingleLocalLaunch() {
        val gmail = AppCatalog.App("com.google.android.gm", "Gmail")
        val catalog = AppCatalog(listOf(gmail))
        val requests = listOf(
            "How do I open Gmail?", "Please don't open Gmail", "  /chat open Gmail",
            "Open Gmail and delete my drafts", "Can you open G?", "Tell me about Gmail.",
        )
        for (request in requests) assertNull(request, RequestRoute.local(request, catalog))
        val ambiguous = AppCatalog(listOf(gmail, AppCatalog.App("example.clone", "Gmail")))
        assertNull(RequestRoute.local("Please open G mail", ambiguous))
    }

    @Test fun clearPhoneRequestsStillGetToolsWithoutAClassifierCall() {
        val messages = listOf(
            "Open Notes", "Can you open Settings?", "Could you please scroll down?",
            "Please go home", "Back!", "Recents", "Tap the save button", "Swipe left",
            "I want you to open Obsidian", "I'd like you to launch Termux", "Let's open Notes",
            "Hey ODCM, please open Chrome", "What is on my screen?", "What's on the screen?",
            "What’s on my screen?", "/task can you tell me what you see",
            "What can you see on my screen?", "Which app am I in?", "Show me my notifications",
            "Read the screen", "Check my messages", "Take a screenshot", "Turn off Bluetooth",
            "Enable Wi-Fi", "Turn the flashlight on", "Turn Do Not Disturb on", "Set an alarm for eight",
            "Change my brightness to half", "Copy this text", "Paste the code",
            "Send a text to Sam", "Call Mom", "Reply to the message", "Search for cats in Chrome",
            "/task do that for me", "/deep open Notes", "  /task do that",
        )
        for (message in messages) assertTrue("Must preserve phone control: $message", RequestRoute.phone(message))
    }
}
