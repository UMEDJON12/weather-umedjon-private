package com.umedjon.weather

import android.content.Context
import java.io.File
import java.time.Instant

/** Bounded local technical log: never include URL, coordinates, query or response body. */
object Diagnostics {
    private var file:File?=null
    fun init(c:Context) { file=File(c.filesDir,"technical.log") }
    @Synchronized fun record(component:String,kind:String) { runCatching {
        val f=file?:return
        if(f.length()>24000)f.writeText("")
        f.appendText("${Instant.now()} ${component.take(30)} ${kind.take(60)}\n")
    } }
}
