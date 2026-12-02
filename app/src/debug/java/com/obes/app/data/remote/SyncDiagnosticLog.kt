package com.obes.app.data.remote

import android.util.Log
import com.obes.app.BuildConfig

internal fun reportSyncDiagnostic(diagnostic: SyncDiagnostic) {
    if (BuildConfig.DEBUG) Log.w("ObesSync", diagnostic.line())
}
