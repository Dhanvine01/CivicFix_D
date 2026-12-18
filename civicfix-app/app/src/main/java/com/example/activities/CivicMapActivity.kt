package com.example.activities

import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.example.R
import com.example.fragments.citizen.CivicMapFragment

class CivicMapActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContentView(R.layout.activity_civic_map)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.civicMapActivityContainer, CivicMapFragment())
                .commit()
        }
    }
}
