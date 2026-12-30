package com.coreinsight.drone.ui.home

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.R
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.databinding.ActivityHomeBinding
import com.coreinsight.drone.domain.model.UserRole
import com.coreinsight.drone.domain.repository.AuthRepository
import com.coreinsight.drone.ui.cleaning.CleaningActivity
import com.coreinsight.drone.ui.hoist.HoistCertActivity
import com.coreinsight.drone.ui.login.LoginActivity
import com.coreinsight.drone.ui.main.MainActivity
import com.coreinsight.drone.ui.progress.CampaignProgressActivity
import com.coreinsight.drone.ui.repair.RepairActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Home screen after login: "Campañas" tiles (one per section the role can use) and the
 * "Estado de avance" tile. Each tile opens the section's existing list on top of this
 * screen, so Back returns here.
 */
@AndroidEntryPoint
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding

    @Inject lateinit var tokenStorage: TokenStorage
    @Inject lateinit var authRepository: AuthRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val role = UserRole.fromValue(tokenStorage.userRole ?: "")
        // Same visibility rules the section toggles used: inspection for drone roles (and for
        // roles that cannot repair, e.g. viewer); repair/cleaning/hoist for repair-capable roles.
        // Tiles the role cannot use are REMOVED (not hidden) so the grid re-flows with no gaps.
        val allowed = setOf(
            binding.tileInspection to (role.canOperateDrone || !role.canRepair),
            binding.tileRepair to role.canRepair,
            binding.tileCleaning to role.canRepair,
            binding.tileHoist to role.canRepair
        ).filter { it.second }.map { it.first }
        compactGrid(binding.gridCampaigns, allowed)
        compactGrid(binding.gridProgress, listOf(binding.tileProgress))

        binding.tileInspection.setOnClickListener { open(MainActivity::class.java) }
        binding.tileRepair.setOnClickListener { open(RepairActivity::class.java) }
        binding.tileCleaning.setOnClickListener { open(CleaningActivity::class.java) }
        binding.tileHoist.setOnClickListener { open(HoistCertActivity::class.java) }
        binding.tileProgress.setOnClickListener { open(CampaignProgressActivity::class.java) }

        binding.btnAbout.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.App_AlertDialog_Green)
                .setTitle("Acerca de")
                .setMessage("${getString(R.string.app_name)}\n\nVersión ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                .setPositiveButton("Cerrar", null)
                .show()
        }
        binding.btnLogout.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.App_AlertDialog_Green)
                .setTitle("Cerrar Sesión")
                .setMessage("¿Seguro que quieres cerrar sesión?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Cerrar Sesión") { _, _ -> logout() }
                .show()
        }
    }

    /** Keeps only [keep] in the grid; an odd last tile spans both columns so no slot stays empty. */
    private fun compactGrid(grid: android.widget.GridLayout, keep: List<android.view.View>) {
        for (i in grid.childCount - 1 downTo 0) {
            val child = grid.getChildAt(i)
            if (child !in keep) grid.removeViewAt(i)
        }
        val count = grid.childCount
        for (i in 0 until count) {
            val lp = grid.getChildAt(i).layoutParams as android.widget.GridLayout.LayoutParams
            val span = if (count % 2 == 1 && i == count - 1) 2 else 1
            lp.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, span, 1f)
            grid.getChildAt(i).layoutParams = lp
        }
    }

    private fun open(target: Class<*>) = startActivity(Intent(this, target))

    private fun logout() {
        lifecycleScope.launch {
            authRepository.logout()
            startActivity(Intent(this@HomeActivity, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
            finish()
        }
    }
}
