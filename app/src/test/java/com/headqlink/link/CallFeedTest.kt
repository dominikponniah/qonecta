package com.headqlink.link

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RConfig

@RunWith(RobolectricTestRunner::class)
@RConfig(sdk = [35], application = android.app.Application::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
class CallFeedTest {
    private val ctx: Context = org.robolectric.RuntimeEnvironment.getApplication()

    @After fun clean() = CallFeed.setForTest(null)

    private fun tap(action: String) = PendingIntent.getBroadcast(ctx, action.hashCode(), Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE)
    private fun sent() = shadowOf(ctx as android.app.Application).broadcastIntents.map { it.action }
    private val anna = Person.Builder().setName("Anna Muster").build()

    private fun post(key: Int, style: Notification.CallStyle?, category: String = Notification.CATEGORY_CALL, build: Notification.Builder.() -> Unit = {}) {
        val b = Notification.Builder(ctx, "c").setSmallIcon(android.R.drawable.ic_menu_call).setCategory(category).setOngoing(true)
        if (style != null) b.setStyle(style)
        b.build()
        CallFeed.posted(ctx, StatusBarNotification("com.example.dialer", "com.example.dialer", key, null, 10, 0, 0, b.apply(build).build(), Process.myUserHandle(), 0))
    }

    private fun incoming() = Notification.CallStyle.forIncomingCall(anna, tap("no"), tap("yes"))
    private fun ongoing() = Notification.CallStyle.forOngoingCall(anna, tap("bye"))

    @Test fun nothingIsReadUntilTheUserTurnsItOn() {
        post(1, incoming())
        assertNull(CallFeed.current())
        Config(ctx).setCarPhone(true)
        post(1, incoming())
        assertEquals("Anna Muster", CallFeed.current()!!.name)
    }

    @Test fun anIncomingCallIsAnsweredThenHungUp() {
        Config(ctx).setCarPhone(true)
        post(1, incoming())
        val ringing = CallFeed.current()!!
        assertTrue(ringing.ringing)
        assertTrue(CallFeed.answer(ctx, ringing))
        assertEquals("yes", sent().last())
        post(1, ongoing()) { setWhen(1_000_000).setShowWhen(true).setUsesChronometer(true) }
        val active = CallFeed.current()!!
        assertFalse(active.ringing)
        assertEquals("1:05", CallFeed.duration(active, 1_065_000))
        assertEquals("1:00:01", CallFeed.duration(active, 4_601_000))
        assertTrue(CallFeed.end(ctx, active))
        assertEquals("bye", sent().last())
    }

    @Test fun decliningUsesTheDeclineButton() {
        Config(ctx).setCarPhone(true)
        post(1, incoming())
        assertTrue(CallFeed.end(ctx, CallFeed.current()!!))
        assertEquals(listOf("no"), sent())
    }

    @Test fun aSecondCallRingsBeforeTheRunningOne() {
        Config(ctx).setCarPhone(true)
        post(1, ongoing())
        post(2, incoming())
        assertTrue(CallFeed.current()!!.ringing)
        CallFeed.removed(CallFeed.current()!!.key)
        assertFalse(CallFeed.current()!!.ringing)
        CallFeed.clear()
        assertNull(CallFeed.current())
    }

    @Test fun theMuteButtonOfThePhoneAppIsOfferedOnce() {
        Config(ctx).setCarPhone(true)
        post(1, ongoing()) { addAction(Notification.Action.Builder(null, "Stumm", tap("mute")).build()) }
        assertEquals(listOf("Stumm"), CallFeed.current()!!.extras.map { it.label })
    }

    @Test fun otherNotificationsAndAppsWithoutCallStyle() {
        Config(ctx).setCarPhone(true)
        post(1, null, Notification.CATEGORY_MESSAGE) { setContentTitle("Nachricht") }
        assertNull(CallFeed.current())
        post(2, null) { setContentTitle("Verpasst").setOngoing(false) }
        assertNull(CallFeed.current())
        post(3, null) { setContentTitle("Anna") }
        val c = CallFeed.current()!!
        assertEquals("Anna", c.name)
        // Ohne Tasten und ohne Berechtigung: ehrlich nein.
        assertFalse(CallFeed.end(ctx, c))
    }

    @Test fun withoutCallStyleTheRingtoneTellsWhetherItRings() {
        Config(ctx).setCarPhone(true)
        post(1, null) { setContentTitle("Anna") }
        assertFalse(CallFeed.current()!!.ringing)
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        am.mode = android.media.AudioManager.MODE_RINGTONE
        CallFeed.recheck(ctx)
        assertTrue(CallFeed.current()!!.ringing)
        am.mode = android.media.AudioManager.MODE_IN_CALL
        CallFeed.recheck(ctx)
        assertFalse(CallFeed.current()!!.ringing)
    }

    @Test fun namesNeverReachTheLog() {
        Config(ctx).setCarPhone(true)
        org.robolectric.shadows.ShadowLog.clear()
        post(1, incoming())
        CallFeed.answer(ctx, CallFeed.current()!!)
        CallFeed.removed(CallFeed.current()!!.key)
        val log = org.robolectric.shadows.ShadowLog.getLogs().joinToString("\n") { it.msg ?: "" }
        assertTrue(log.contains("Telefon: klingelt"))
        assertFalse(log.contains("Anna"))
    }
}
