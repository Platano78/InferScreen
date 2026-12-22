package app.inferscreen

import app.inferscreen.ui.PermissionRows
import app.inferscreen.ui.PermissionRows.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionRowsTest {
    private fun kinds(sdk: Int, wall: Boolean) = PermissionRows.rows(sdk, wall).map { it.kind }

    @Test fun `api 30 wall panel asks camera and location`() {
        assertEquals(listOf(Kind.CAMERA, Kind.LOCATION), kinds(30, true))
        assertEquals(
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
            PermissionRows.rows(30, true)[1].permissions,
        )
    }

    @Test fun `api 30 phone asks location only`() = assertEquals(listOf(Kind.LOCATION), kinds(30, false))

    @Test fun `api 34 wall panel asks camera and nearby`() {
        assertEquals(listOf(Kind.CAMERA, Kind.NEARBY), kinds(34, true))
        assertEquals(
            listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
            PermissionRows.rows(34, true)[1].permissions,
        )
    }

    @Test fun `api 34 phone asks nearby only and never camera`() = assertEquals(listOf(Kind.NEARBY), kinds(34, false))

    @Test fun `scanner requirement comes from the same rows`() {
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), PermissionRows.scanPermissions(30))
        assertEquals(PermissionRows.rows(34, false)[0].permissions, PermissionRows.scanPermissions(34))
    }
}
