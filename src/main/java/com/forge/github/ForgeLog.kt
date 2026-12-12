package com.forge.github

import android.util.Log

internal object ForgeLog {
    private const val TAG = "Forge"

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
    }
}
