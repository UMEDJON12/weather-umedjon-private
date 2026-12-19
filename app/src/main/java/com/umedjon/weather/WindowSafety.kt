package com.umedjon.weather

import android.view.View
import android.view.ViewGroup
import androidx.core.view.*

/** One persistent owner of bars, cutout and IME insets. Padding is replaced, never accumulated. */
object WindowSafety {
    fun install(root:ViewGroup) {
        ViewGroupCompat.installCompatInsetsDispatch(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view,insets->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view:View) { ViewCompat.requestApplyInsets(view) }
            override fun onViewDetachedFromWindow(view:View) {}
        })
        if(root.isAttachedToWindow)ViewCompat.requestApplyInsets(root)
    }
}
