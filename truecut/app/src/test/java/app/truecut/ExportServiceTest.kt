package app.truecut

import android.content.pm.ServiceInfo
import app.truecut.edit.Project
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ExportServiceTest {
    /** Android ends the app when a service in the foreground doesn't say what it is there for. */
    private fun type(): Int {
        ExportService.start(RuntimeEnvironment.getApplication(), Project(1, ""))
        return Robolectric.buildService(ExportService::class.java).create().get().apply { onStartCommand(null, 0, 1) }.foregroundServiceType
    }

    @Test @Config(sdk = [35]) fun saysThatItProcessesMedia() = assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, type())
    @Test @Config(sdk = [34]) fun saysThatItSavesData() = assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, type())
}
