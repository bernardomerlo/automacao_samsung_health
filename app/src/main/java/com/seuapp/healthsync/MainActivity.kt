package com.seuapp.healthsync

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.error.ResolvablePlatformException
import com.seuapp.healthsync.databinding.ActivityMainBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Single-screen UI for granting Samsung Health permissions, configuring the REST endpoint,
 * toggling hourly periodic sync, triggering manual sync, and inspecting the latest sync status.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SyncPrefs
    private lateinit var healthDataRepository: HealthDataRepository
    private var isUpdatingSwitch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = SyncPrefs(this)
        healthDataRepository = HealthDataRepository(this)

        restoreConfig()
        bindActions()
    }

    override fun onResume() {
        super.onResume()
        renderStoredLog()
        refreshPermissionStatus()
    }

    override fun onPause() {
        super.onPause()
        saveEndpointConfig()
    }

    private fun restoreConfig() {
        binding.etEndpointUrl.setText(prefs.endpointUrl)
        binding.etAuthHeader.setText(prefs.authHeader)

        setSwitchCheckedSilently(prefs.periodicSyncEnabled)
        renderStoredLog()
    }

    private fun bindActions() {
        binding.btnRequestPermissions.setOnClickListener {
            requestHealthPermissions()
        }

        binding.btnSyncNow.setOnClickListener {
            triggerManualSync()
        }

        binding.switchPeriodicSync.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitch) return@setOnCheckedChangeListener
            handlePeriodicToggle(isChecked)
        }
    }

    private fun saveEndpointConfig() {
        prefs.endpointUrl = binding.etEndpointUrl.text?.toString().orEmpty()
        prefs.authHeader = binding.etAuthHeader.text?.toString().orEmpty()
    }

    private fun refreshPermissionStatus() {
        lifecycleScope.launch {
            try {
                val granted = healthDataRepository.hasPermissions()
                updatePermissionBadge(
                    text = getString(
                        if (granted) R.string.status_permissions_granted
                        else R.string.status_permissions_missing
                    ),
                    isOk = granted
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: ResolvablePlatformException) {
                updatePermissionBadge(
                    text = getString(R.string.status_permissions_unavailable),
                    isOk = false
                )
            } catch (_: HealthDataException) {
                updatePermissionBadge(
                    text = getString(R.string.status_permissions_missing),
                    isOk = false
                )
            }
        }
    }

    private fun requestHealthPermissions() {
        binding.btnRequestPermissions.isEnabled = false
        lifecycleScope.launch {
            try {
                val granted = healthDataRepository.requestPermissions(this@MainActivity)
                updatePermissionBadge(
                    text = getString(
                        if (granted) R.string.status_permissions_granted
                        else R.string.status_permissions_missing
                    ),
                    isOk = granted
                )
                updateStatusLog(
                    if (granted) "Permissões do Samsung Health concedidas."
                    else "Permissões do Samsung Health não concedidas."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ResolvablePlatformException) {
                if (e.hasResolution) {
                    updateStatusLog("Samsung Health requer ação do usuário. Abrindo resolução...")
                    e.resolve(this@MainActivity)
                } else {
                    updateStatusLog("Samsung Health indisponível: ${e.errorMessage}")
                }
            } catch (e: HealthDataException) {
                updateStatusLog("Erro Samsung Health (${e.errorCode}): ${e.errorMessage}")
            } catch (e: Exception) {
                updateStatusLog("Erro ao pedir permissões: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                binding.btnRequestPermissions.isEnabled = true
            }
        }
    }

    private fun triggerManualSync() {
        saveEndpointConfig()
        if (prefs.endpointUrl.isBlank()) {
            binding.etEndpointUrl.error = "Informe a URL do endpoint"
            updateStatusLog("Erro: informe a URL do endpoint antes de sincronizar.")
            return
        }
        binding.etEndpointUrl.error = null
        binding.btnSyncNow.isEnabled = false

        val request = HealthSyncWorker.enqueueOneTimeSync(this)
        WorkManager.getInstance(this)
            .getWorkInfoByIdLiveData(request.id)
            .observe(this) { workInfo ->
                if (workInfo == null) return@observe
                when (workInfo.state) {
                    WorkInfo.State.ENQUEUED -> {
                        if (workInfo.runAttemptCount > 0) {
                            renderStoredLog()
                            binding.btnSyncNow.isEnabled = true
                        } else {
                            binding.tvStatusLog.text = formatUiLog("Sincronização na fila (aguardando rede)...")
                        }
                    }
                    WorkInfo.State.RUNNING -> {
                        binding.tvStatusLog.text = formatUiLog("Sincronizando dados do Samsung Health...")
                    }
                    WorkInfo.State.SUCCEEDED,
                    WorkInfo.State.FAILED -> {
                        renderStoredLog()
                        binding.btnSyncNow.isEnabled = true
                    }
                    WorkInfo.State.BLOCKED -> {
                        binding.tvStatusLog.text = formatUiLog("Aguardando restrições de rede...")
                    }
                    WorkInfo.State.CANCELLED -> {
                        updateStatusLog("Sincronização cancelada.")
                        binding.btnSyncNow.isEnabled = true
                    }
                }
            }
    }

    private fun handlePeriodicToggle(enabled: Boolean) {
        saveEndpointConfig()
        if (enabled) {
            if (prefs.endpointUrl.isBlank()) {
                binding.etEndpointUrl.error = "Informe a URL do endpoint"
                setSwitchCheckedSilently(false)
                prefs.periodicSyncEnabled = false
                updateStatusLog("Erro: informe a URL antes de ativar o sync periódico.")
                return
            }
            binding.etEndpointUrl.error = null
            prefs.periodicSyncEnabled = true
            HealthSyncWorker.schedulePeriodicSync(this)
            updateStatusLog("Sync periódico ativado (intervalo: 1 hora, requer rede conectada).")
        } else {
            prefs.periodicSyncEnabled = false
            HealthSyncWorker.cancelPeriodicSync(this)
            updateStatusLog("Sync periódico desativado.")
        }
    }

    private fun setSwitchCheckedSilently(checked: Boolean) {
        isUpdatingSwitch = true
        binding.switchPeriodicSync.isChecked = checked
        isUpdatingSwitch = false
    }

    private fun updatePermissionBadge(text: String, isOk: Boolean) {
        binding.tvPermissionStatus.text = text
        val colorRes = if (isOk) R.color.status_ok else R.color.status_warn
        binding.tvPermissionStatus.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun updateStatusLog(message: String) {
        val formatted = formatUiLog(message)
        prefs.lastStatusLog = formatted
        binding.tvStatusLog.text = formatted
    }

    private fun renderStoredLog() {
        val stored = prefs.lastStatusLog
        binding.tvStatusLog.text = stored.ifBlank { getString(R.string.status_no_logs) }
    }

    private fun formatUiLog(message: String): String {
        val ts = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now())
        return "[$ts] $message"
    }
}
