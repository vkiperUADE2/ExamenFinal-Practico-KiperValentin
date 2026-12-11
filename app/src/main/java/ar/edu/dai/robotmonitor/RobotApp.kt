package ar.edu.dai.robotmonitor

import android.app.Application
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.remote.ApiClient

/** Vive lo mismo que el proceso: un único cliente HTTP, base y repositorio. */
class RobotApp : Application() {
    val repository by lazy {
        RobotRepository(ApiClient(MockSettings(this)), RobotDatabase.get(this).robotDao())
    }
}
