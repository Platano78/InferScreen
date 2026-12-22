package app.inferscreen.ui

import java.io.File

/** Test manifests. The v1 text is an inline fixture (schema 1 is still read, and its creature words and
 *  creature box need coverage); the public railyard manifest is the only file read from art/scenes. */
object TestPacks {
    const val V1_ID = "harbor"

    val V1_TEXT = """
{
 "schema": "inferscreen-scene-pack/1",
 "id": "$V1_ID",
 "title": "Harbor fixture",
 "private": true,
 "license_note": "Test fixture.",
 "frame": {"w": 960, "h": 480},
 "tods": ["day", "dusk", "night"],
 "weathers": ["calm", "choppy", "storm"],
 "events": {
  "roar": {"audio": true},
  "charge": {"audio": false},
  "breath": {"audio": false},
  "strain": {"audio": false},
  "quiet_end": {"audio": true},
  "model_swap": {"audio": true}
 },
 "clips": {
  "loop": "loop_{tod}_{weather}.mp4",
  "transition": "tr_{tod}_{from}_to_{to}.mp4",
  "event": "ev_{kind}_{tod}_{weather}.mp4",
  "fps": 24,
  "frames": 97
 },
 "placement": {
  "horizon_y": 299,
  "moon": {"cx": 221, "cy": 56, "r": 61},
  "creature": {"box": [354, 52, 300, 313]},
  "towers": [
   {"slot": 1, "box": [15, 130, 135, 198], "waterline_y": 327, "lean_deg": -10.1, "roof": [88, 130]},
   {"slot": 2, "box": [153, 151, 106, 164], "waterline_y": 314, "lean_deg": -10.8, "roof": [209, 151]},
   {"slot": 3, "box": [250, 165, 99, 149], "waterline_y": 313, "lean_deg": -14.4, "roof": [315, 165]},
   {"slot": 4, "box": [601, 130, 119, 191], "waterline_y": 320, "lean_deg": 12.9, "roof": [644, 130]},
   {"slot": 5, "box": [725, 109, 177, 227], "waterline_y": 335, "lean_deg": -16.1, "roof": [835, 109]}
  ]
 }
}
""".trimIndent()

    fun v1(): ScenePack = (ScenePack.parse(V1_TEXT) as PackParse.Ok).pack

    /** [v1] declaring only the three slice-1 events (arrival, seat up, job done), the shape the director tests assume. */
    fun slice1(): ScenePack = v1().copy(
        events = mapOf(EventKind.ARRIVAL to true, EventKind.SEAT_UP to false, EventKind.JOB_DONE to false),
    )

    /** The public rail-yard manifest, found by walking up from the test's working dir. */
    fun railyardText(): String {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, "art/scenes/railyard/pack.json")
            if (f.isFile) return f.readText()
            d = d.parentFile
        }
        error("art/scenes/railyard/pack.json not reachable from ${System.getProperty("user.dir")}")
    }
}
