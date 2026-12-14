package com.example

import android.app.Application
import com.example.core.data.DroidSpaceRepository

class DroidSpaceApplication : Application() {
    val repository: DroidSpaceRepository by lazy { DroidSpaceRepository(this) }
}
