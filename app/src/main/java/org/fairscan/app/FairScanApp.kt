/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.fairscan.app

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.fairscan.app.data.FileLogger
import org.fairscan.app.data.FileManager
import org.fairscan.app.data.LogRepository
import org.fairscan.app.data.OcrLanguageRepository
import org.fairscan.app.domain.ImageSegmentationService
import org.fairscan.app.domain.OcrService
import org.fairscan.app.platform.AndroidImageLoader
import org.fairscan.app.platform.AndroidPdfWriter
import org.fairscan.app.ui.screens.camera.CameraViewModel
import org.fairscan.app.ui.screens.settings.SettingsRepository
import org.fairscan.app.ui.screens.settings.SettingsViewModel
import java.io.File

class FairScanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppContainerHolder.init(this)
    }
}

// Not a property of FairScanApp, so that code using the AppContainer doesn't depend on which
// Application class the process runs.
object AppContainerHolder {
    lateinit var instance: AppContainer
        private set

    fun init(context: Context, options: AppContainerOptions = AppContainerOptions()) {
        instance = AppContainer(context.applicationContext, options)
        instance.cleanOrphanSessions()
    }
}

const val THUMBNAIL_SIZE_DP = 120

private val Context.dataStore by preferencesDataStore(name = "fairscan_settings")

// Options for running FairScan's UI inside another app. FairScan itself uses the defaults.
data class AppContainerOptions(
    // Subdirectory of filesDir and cacheDir that holds FairScan's files. "" means filesDir and
    // cacheDir themselves.
    val storageSubdir: String = "",
    // Whether the About screen shows the "Support" section (contact by email, copy logs). An app
    // that embeds FairScan may want to handle support requests itself.
    val showSupport: Boolean = true,
)

class AppContainer(context: Context, options: AppContainerOptions = AppContainerOptions()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val showSupport = options.showSupport

    // mkdirs() unconditionally (a no-op when unprefixed, since filesDir/cacheDir already exist):
    // some consumers, e.g. LogRepository, write into these roots without creating them first.
    val filesRoot = storageRoot(context.filesDir, options.storageSubdir).apply { mkdirs() }
    private val cacheDir = storageRoot(context.cacheDir, options.storageSubdir).apply { mkdirs() }

    private val dataStore = context.dataStore
    val preparationDir = File(cacheDir, "pdfs")
    val ocrLanguageRepository =
        OcrLanguageRepository(dataStore, File(filesRoot, "tesseract/tessdata"))
    val ocrService = OcrService(ocrLanguageRepository, scope)
    val fileManager = FileManager(
        preparationDir,
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        AndroidPdfWriter(ocrService, context.assets)
    )
    val logRepository = LogRepository(File(filesRoot, "logs.txt"))
    val logger = FileLogger(logRepository)
    val imageSegmentationService = ImageSegmentationService(context, logger)
    val imageLoader = AndroidImageLoader(context.contentResolver)
    val settingsRepository = SettingsRepository(context, dataStore, scope)

    private var scanningInitialized = false

    // Not done at construction: the process also starts for other reasons than scanning, e.g. when
    // another app reads an exported PDF through the FileProvider. Loading the LiteRT segmentation
    // model and the OCR data would be wasted work then.
    fun ensureScanningInitialized() {
        if (scanningInitialized) return
        scanningInitialized = true
        scope.launch { imageSegmentationService.initialize() }
        scope.launch { ocrService.initialize() }
    }

    @Suppress("UNCHECKED_CAST")
    inline fun <reified VM : ViewModel> viewModelFactory(
        crossinline create: (AppContainer) -> VM
    ) = object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            return create(this@AppContainer) as T
        }
    }

    val cameraViewModelFactory = viewModelFactory { CameraViewModel(it) }
    val settingsViewModelFactory = viewModelFactory { SettingsViewModel(it) }

    // Runs off the calling thread: it is called during process start, on the main thread.
    fun cleanOrphanSessions() {
        scope.launch(Dispatchers.IO) {
            val sessionsRoot = sessionsRoot()
            if (!sessionsRoot.exists()) return@launch

            val now = System.currentTimeMillis()

            sessionsRoot.listFiles()
                ?.filter { it.isDirectory }
                ?.forEach { dir ->
                    if (isOldSession(dir, now)) {
                        dir.deleteRecursively()
                    }
                }
        }
    }

    fun sessionsRoot(): File = File(cacheDir, "sessions")

    private fun storageRoot(dir: File, subdir: String): File =
        if (subdir.isEmpty()) dir else File(dir, subdir)

    private fun isOldSession(dir: File, now: Long): Boolean {
        val lastModified = dir.lastModified()
        return now - lastModified > 24 * 60 * 60 * 1000 // 24h
    }
}

class SessionViewModelFactory(
    private val application: Application,
    private val launchMode: LaunchMode,
    private val appContainer: AppContainer
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return SessionViewModel(application, launchMode, appContainer) as T
    }
}
