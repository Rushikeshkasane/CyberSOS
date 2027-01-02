package com.example.cybersos

import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

internal object AuthSessionController {
    fun confirmLogout(activity: AppCompatActivity) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.auth_logout_title)
            .setMessage(R.string.auth_logout_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.auth_logout) { _, _ ->
                activity.lifecycleScope.launch {
                    try {
                        AuthRepository.getInstance(activity.applicationContext).logout()
                        Toast.makeText(activity, R.string.auth_logout_success, Toast.LENGTH_SHORT)
                            .show()
                        returnToLogin(activity)
                    } catch (error: AuthTokenStorageException) {
                        Toast.makeText(
                            activity,
                            R.string.auth_logout_storage_error,
                            Toast.LENGTH_LONG
                        ).show()
                    } catch (_: Exception) {
                        Toast.makeText(
                            activity,
                            R.string.auth_logout_server_error,
                            Toast.LENGTH_LONG
                        ).show()
                        returnToLogin(activity)
                    }
                }
            }
            .show()
    }

    private fun returnToLogin(activity: AppCompatActivity) {
        activity.startActivity(
            Intent(activity, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        activity.finish()
    }
}
