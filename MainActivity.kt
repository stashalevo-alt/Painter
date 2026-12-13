package com.example.geminipainter

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        col.addView(TextView(this).apply {
            textSize = 16f
            text = "1. Нажми кнопку ниже и включи «Gemini Painter» в спец. возможностях.\n\n" +
                "2. Открой ibis Paint, выбери кисть и цвет. Поверх появится панель: " +
                "сначала поле для API-ключа Gemini, потом поле для промта.\n\n" +
                "3. Нажми «Старт». Gemini смотрит на экран и рисует пальцем. «Стоп» останавливает."
        })
        col.addView(Button(this).apply {
            text = "Открыть спец. возможности"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        setContentView(col)
    }
}
