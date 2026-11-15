package dev.kn.robot

import java.sql.DriverManager
import java.util.logging.Logger

class RobotContext(val settings: RobotSettings) {
    val logger: Logger = Logger.getLogger("KN-Robot")
    fun openConnection() = DriverManager.getConnection(settings.jdbc, settings.user, settings.password)
}
