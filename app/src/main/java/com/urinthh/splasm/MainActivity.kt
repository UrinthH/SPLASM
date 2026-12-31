package com.urinthh.splasm

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "SPLASM\nVersion 0.1.0"
            textSize = 24f
            gravity = Gravity.CENTER
        })
    }
}
