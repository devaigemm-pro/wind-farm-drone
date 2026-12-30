package com.coreinsight.drone.ui.progress

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dagger.hilt.android.AndroidEntryPoint

/** Hosts the read-only "Avance de campañas" dashboard (entry from the home screens). */
@AndroidEntryPoint
class CampaignProgressActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(com.coreinsight.drone.R.layout.activity_campaign_progress)
    }
}
