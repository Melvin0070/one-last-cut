package com.onelastcut.app

import android.app.Application

class OneLastCutApp : Application() {
    val graph by lazy { AppGraph(filesDir) }
}
