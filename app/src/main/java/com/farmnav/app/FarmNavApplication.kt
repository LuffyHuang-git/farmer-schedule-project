package com.farmnav.app

import android.app.Application
import com.farmnav.app.data.remote.FirebaseFarmNavRepository
import com.farmnav.app.data.remote.SyncPreferences
import com.farmnav.app.data.repository.FarmNavRepository
import com.farmnav.app.location.LocationTracker
import com.farmnav.app.location.VoiceAnnouncer

class FarmNavApplication : Application() {

    private val syncPreferences: SyncPreferences by lazy {
        SyncPreferences(this)
    }

    val repository: FarmNavRepository by lazy {
        FirebaseFarmNavRepository(
            context = this,
            prefs = syncPreferences
        )
    }

    val locationTracker: LocationTracker by lazy {
        LocationTracker(this)
    }

    val voiceAnnouncer: VoiceAnnouncer by lazy {
        VoiceAnnouncer(this)
    }
}
