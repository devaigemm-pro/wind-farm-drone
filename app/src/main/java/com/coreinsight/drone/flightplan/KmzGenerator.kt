package com.coreinsight.drone.flightplan

import android.content.Context
import com.coreinsight.drone.domain.model.FlightPlan
import com.coreinsight.drone.domain.model.Waypoint
import com.coreinsight.drone.domain.model.WaypointAction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generates KMZ files compatible with DJI MSDK V5 wayline missions.
 * The KMZ contains a waylines.wpml file that defines the mission parameters.
 */
@Singleton
class KmzGenerator @Inject constructor(
    @ApplicationContext private val context: Context
) {

    /**
     * Generate a KMZ file from a flight plan and return the file path.
     */
    fun generateKmz(flightPlan: FlightPlan): File {
        val kmzDir = File(context.filesDir, "flight_plans")
        kmzDir.mkdirs()

        val kmzFile = File(kmzDir, "mission_${flightPlan.turbineId}_${System.currentTimeMillis()}.kmz")

        ZipOutputStream(BufferedOutputStream(FileOutputStream(kmzFile))).use { zos ->
            // Add the waylines.wpml file
            zos.putNextEntry(ZipEntry("wpmz/waylines.wpml"))
            val wpml = generateWpml(flightPlan)
            zos.write(wpml.toByteArray())
            zos.closeEntry()

            // Add the template.kml file
            zos.putNextEntry(ZipEntry("wpmz/template.kml"))
            val kml = generateTemplateKml(flightPlan)
            zos.write(kml.toByteArray())
            zos.closeEntry()
        }

        return kmzFile
    }

    /**
     * Generate the DJI Wayline WPML content.
     * This format is compatible with IWaypointMissionManager in MSDK V5.
     */
    private fun generateWpml(flightPlan: FlightPlan): String {
        val waypoints = flightPlan.waypoints
        val config = flightPlan.config

        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:wpml="http://www.dji.com/wpmz/1.0.6">""")
        sb.appendLine("""<Document>""")

        // Mission config
        sb.appendLine("""  <wpml:missionConfig>""")
        sb.appendLine("""    <wpml:flyToWaylineMode>safely</wpml:flyToWaylineMode>""")
        sb.appendLine("""    <wpml:finishAction>goHome</wpml:finishAction>""")
        sb.appendLine("""    <wpml:exitOnRCLost>executeLostAction</wpml:exitOnRCLost>""")
        sb.appendLine("""    <wpml:executeRCLostAction>goBack</wpml:executeRCLostAction>""")
        sb.appendLine("""    <wpml:globalTransitionalSpeed>${config.flightSpeedMs}</wpml:globalTransitionalSpeed>""")
        sb.appendLine("""    <wpml:droneInfo>""")
        sb.appendLine("""      <wpml:droneEnumValue>89</wpml:droneEnumValue>""") // Matrice 4E
        sb.appendLine("""      <wpml:droneSubEnumValue>0</wpml:droneSubEnumValue>""")
        sb.appendLine("""    </wpml:droneInfo>""")
        sb.appendLine("""  </wpml:missionConfig>""")

        // Folder with waypoints
        sb.appendLine("""  <Folder>""")
        sb.appendLine("""    <wpml:templateId>0</wpml:templateId>""")
        sb.appendLine("""    <wpml:executeHeightMode>relativeToStartPoint</wpml:executeHeightMode>""")
        sb.appendLine("""    <wpml:waylineId>0</wpml:waylineId>""")
        sb.appendLine("""    <wpml:autoFlightSpeed>${config.flightSpeedMs}</wpml:autoFlightSpeed>""")

        waypoints.forEachIndexed { index, waypoint ->
            sb.appendLine(generateWaypointXml(index, waypoint))
        }

        sb.appendLine("""  </Folder>""")
        sb.appendLine("""</Document>""")
        sb.appendLine("""</kml>""")

        return sb.toString()
    }

    private fun generateWaypointXml(index: Int, waypoint: Waypoint): String {
        val sb = StringBuilder()
        sb.appendLine("""    <Placemark>""")
        sb.appendLine("""      <Point>""")
        sb.appendLine("""        <coordinates>${waypoint.longitude},${waypoint.latitude}</coordinates>""")
        sb.appendLine("""      </Point>""")
        sb.appendLine("""      <wpml:index>$index</wpml:index>""")
        sb.appendLine("""      <wpml:executeHeight>${waypoint.altitudeM}</wpml:executeHeight>""")
        sb.appendLine("""      <wpml:waypointSpeed>${waypoint.flightSpeedMs}</wpml:waypointSpeed>""")
        sb.appendLine("""      <wpml:waypointHeadingParam>""")
        sb.appendLine("""        <wpml:waypointHeadingMode>towardPOI</wpml:waypointHeadingMode>""")
        sb.appendLine("""        <wpml:waypointHeadingAngle>${waypoint.gimbalYaw}</wpml:waypointHeadingAngle>""")
        sb.appendLine("""      </wpml:waypointHeadingParam>""")
        sb.appendLine("""      <wpml:waypointTurnParam>""")
        sb.appendLine("""        <wpml:waypointTurnMode>toPointAndStopWithDiscontinuityCurvature</wpml:waypointTurnMode>""")
        sb.appendLine("""        <wpml:waypointTurnDampingDist>0</wpml:waypointTurnDampingDist>""")
        sb.appendLine("""      </wpml:waypointTurnParam>""")

        // Gimbal action
        sb.appendLine("""      <wpml:actionGroup>""")
        sb.appendLine("""        <wpml:actionGroupId>${index * 2}</wpml:actionGroupId>""")
        sb.appendLine("""        <wpml:actionGroupStartIndex>$index</wpml:actionGroupStartIndex>""")
        sb.appendLine("""        <wpml:actionGroupEndIndex>$index</wpml:actionGroupEndIndex>""")
        sb.appendLine("""        <wpml:actionGroupMode>sequence</wpml:actionGroupMode>""")
        sb.appendLine("""        <wpml:actionTrigger>""")
        sb.appendLine("""          <wpml:actionTriggerType>reachPoint</wpml:actionTriggerType>""")
        sb.appendLine("""        </wpml:actionTrigger>""")

        // Rotate gimbal
        sb.appendLine("""        <wpml:action>""")
        sb.appendLine("""          <wpml:actionId>0</wpml:actionId>""")
        sb.appendLine("""          <wpml:actionActuatorFunc>rotateGimbal</wpml:actionActuatorFunc>""")
        sb.appendLine("""          <wpml:actionActuatorFuncParam>""")
        sb.appendLine("""            <wpml:gimbalPitchRotateAngle>${waypoint.gimbalPitch}</wpml:gimbalPitchRotateAngle>""")
        sb.appendLine("""            <wpml:gimbalRollRotateAngle>0</wpml:gimbalRollRotateAngle>""")
        sb.appendLine("""            <wpml:gimbalYawRotateAngle>${waypoint.gimbalYaw}</wpml:gimbalYawRotateAngle>""")
        sb.appendLine("""            <wpml:gimbalRotateMode>absoluteAngle</wpml:gimbalRotateMode>""")
        sb.appendLine("""          </wpml:actionActuatorFuncParam>""")
        sb.appendLine("""        </wpml:action>""")

        // Take photo
        if (waypoint.actions.contains(WaypointAction.TAKE_PHOTO)) {
            sb.appendLine("""        <wpml:action>""")
            sb.appendLine("""          <wpml:actionId>1</wpml:actionId>""")
            sb.appendLine("""          <wpml:actionActuatorFunc>takePhoto</wpml:actionActuatorFunc>""")
            sb.appendLine("""          <wpml:actionActuatorFuncParam>""")
            sb.appendLine("""            <wpml:payloadPositionIndex>0</wpml:payloadPositionIndex>""")
            sb.appendLine("""          </wpml:actionActuatorFuncParam>""")
            sb.appendLine("""        </wpml:action>""")
        }

        sb.appendLine("""      </wpml:actionGroup>""")
        sb.appendLine("""    </Placemark>""")

        return sb.toString()
    }

    /**
     * Generate a simple template KML for visual reference.
     */
    private fun generateTemplateKml(flightPlan: FlightPlan): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:wpml="http://www.dji.com/wpmz/1.0.6">""")
        sb.appendLine("""<Document>""")
        sb.appendLine("""  <wpml:author>CoreInsightDrone</wpml:author>""")
        sb.appendLine("""  <wpml:createTime>${System.currentTimeMillis()}</wpml:createTime>""")
        sb.appendLine("""  <wpml:updateTime>${System.currentTimeMillis()}</wpml:updateTime>""")

        sb.appendLine("""  <Folder>""")
        sb.appendLine("""    <wpml:templateType>waypoint</wpml:templateType>""")
        sb.appendLine("""    <wpml:templateId>0</wpml:templateId>""")
        sb.appendLine("""    <wpml:autoFlightSpeed>${flightPlan.config.flightSpeedMs}</wpml:autoFlightSpeed>""")
        sb.appendLine("""    <wpml:waylineCoordinateSysParam>""")
        sb.appendLine("""      <wpml:coordinateMode>WGS84</wpml:coordinateMode>""")
        sb.appendLine("""      <wpml:heightMode>relativeToStartPoint</wpml:heightMode>""")
        sb.appendLine("""    </wpml:waylineCoordinateSysParam>""")
        sb.appendLine("""    <wpml:globalWaypointHeadingParam>""")
        sb.appendLine("""      <wpml:waypointHeadingMode>followWayline</wpml:waypointHeadingMode>""")
        sb.appendLine("""    </wpml:globalWaypointHeadingParam>""")

        flightPlan.waypoints.forEachIndexed { index, wp ->
            sb.appendLine("""    <Placemark>""")
            sb.appendLine("""      <Point>""")
            sb.appendLine("""        <coordinates>${wp.longitude},${wp.latitude}</coordinates>""")
            sb.appendLine("""      </Point>""")
            sb.appendLine("""      <wpml:index>$index</wpml:index>""")
            sb.appendLine("""      <wpml:executeHeight>${wp.altitudeM}</wpml:executeHeight>""")
            sb.appendLine("""      <wpml:waypointSpeed>${wp.flightSpeedMs}</wpml:waypointSpeed>""")
            sb.appendLine("""    </Placemark>""")
        }

        sb.appendLine("""  </Folder>""")
        sb.appendLine("""</Document>""")
        sb.appendLine("""</kml>""")

        return sb.toString()
    }

    /**
     * Delete a KMZ file after mission upload.
     */
    fun deleteKmz(file: File) {
        if (file.exists()) {
            file.delete()
        }
    }

    /**
     * Get all generated KMZ files for cleanup.
     */
    fun getGeneratedFiles(): List<File> {
        val dir = File(context.filesDir, "flight_plans")
        return dir.listFiles()?.toList() ?: emptyList()
    }
}
