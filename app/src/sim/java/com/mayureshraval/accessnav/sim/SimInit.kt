package com.mayureshraval.accessnav.sim

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import com.mayureshraval.accessnav.ui.SettingsScreen
import com.mayureshraval.accessnav.ui.SetupChecklist
import com.mayureshraval.accessnav.util.SimHooks

/** Runs when Mayuresh Sim starts, before anything else, and plugs in [SimLink]. */
class SimInit : ContentProvider() {
    override fun onCreate(): Boolean {
        val ctx = context?.applicationContext ?: return false
        // A made-up GPS left behind by an earlier run that was stopped
        // before it could give the real one back.
        SimLink.giveBack(ctx)
        SimHooks.onSimFrame = { SimLink.onFrame(ctx, it) }
        SimHooks.onDashGone = { SimLink.giveBack(ctx) }
        SetupChecklist.testChecks = { SimChecks.items(it) }
        SimHooks.findDash = { done -> SimFinder.find(ctx, done) }
        SettingsScreen.fakeAlertsPage = { FakeAlertsPage.build(it) }
        return true
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
