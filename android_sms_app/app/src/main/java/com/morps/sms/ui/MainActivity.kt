package com.morps.sms.ui

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import com.morps.sms.SpamBlockerApp
import com.morps.sms.ui.screens.HomeScreen
import com.morps.sms.ui.theme.MorpsTheme
import com.morps.sms.ui.viewmodel.MessagesViewModel
import com.morps.sms.ui.viewmodel.MessagesViewModelFactory
import com.morps.sms.util.ContactUtils

class MainActivity : FragmentActivity() {

    private lateinit var viewModel: MessagesViewModel
    private var smsObserver: ContentObserver? = null

    private val defaultSmsRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        requestAppPermissions()
        viewModel.syncExistingSms(this)
    }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.syncExistingSms(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as SpamBlockerApp
        val factory = MessagesViewModelFactory(app.repository)
        viewModel = ViewModelProvider(this, factory)[MessagesViewModel::class.java]

        if (!requestDefaultSmsRoleIfNeeded()) {
            requestAppPermissions()
        }
        registerSmsObserver()

        setContent {
            MorpsTheme {
                HomeScreen(
                    viewModel = viewModel,
                    onComposeClick = {
                        startActivity(Intent(this, ComposeActivity::class.java))
                    }
                )
            }
        }

        // Automatic one-time deep re-scan on AI model upgrade
        checkAndApplyAiUpgradeSync()
    }

    private fun checkAndApplyAiUpgradeSync() {
        val prefs = getSharedPreferences("morps_sms_customization_prefs", Context.MODE_PRIVATE)
        val lastModelVersion = prefs.getInt("pref_ai_model_version", 1)
        val currentModelVersion = 3
        if (lastModelVersion < currentModelVersion) {
            prefs.edit().putInt("pref_ai_model_version", currentModelVersion).apply()
            viewModel.syncExistingSms(this, forceFullSync = true)
        }
    }

    private var lastSyncTime: Long = 0L

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        if (::viewModel.isInitialized && (now - lastSyncTime > 45000L)) {
            lastSyncTime = now
            ContactUtils.clearCache()
            viewModel.syncExistingSms(this)
        }
    }

    private fun registerSmsObserver() {
        if (smsObserver == null) {
            smsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    super.onChange(selfChange)
                    val now = System.currentTimeMillis()
                    if (::viewModel.isInitialized && (now - lastSyncTime > 2500L)) {
                        lastSyncTime = now
                        viewModel.syncExistingSms(this@MainActivity)
                    }
                }
            }
            try {
                contentResolver.registerContentObserver(
                    Telephony.Sms.CONTENT_URI,
                    true,
                    smsObserver!!
                )
            } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        smsObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {}
        }
    }

    /**
     * Prompts the user to set this app as the default SMS app if not already held.
     * Returns true if a role-request dialog was launched.
     */
    private fun requestDefaultSmsRoleIfNeeded(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (roleManager.isRoleAvailable(RoleManager.ROLE_SMS) && !roleManager.isRoleHeld(RoleManager.ROLE_SMS)) {
                val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
                defaultSmsRoleLauncher.launch(intent)
                return true
            }
        } else {
            val defaultPackage = Telephony.Sms.getDefaultSmsPackage(this)
            if (defaultPackage != packageName) {
                val intent = Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
                    putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
                }
                defaultSmsRoleLauncher.launch(intent)
                return true
            }
        }
        return false
    }

    /**
     * Requests only ungranted runtime contacts, SMS, phone, and notification permissions.
     */
    private fun requestAppPermissions() {
        val permissions = mutableListOf(
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.SEND_SMS,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
        }
    }
}
