package app.inferscreen.ui.cockpit

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetDocParser
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat

/**
 * The live `/deviceinfo/state` -> `fleet_state` document captured off the real producer
 * 2026-08-30 04:34Z, trimmed to the fields this app parses. Copied from the capture, NOT invented:
 * every id, port, state, `herald`, `occupant`, `commands` roster and `leaf.inferred_from` string
 * below is what the wire actually carried.
 *
 * 🔴 The row this whole slice exists for is the senior seat:
 * `state=serving`, `herald=false`, `occupant.short_display="FLASHNEXT-UN"`. The shipped CONTROL
 * surface rendered that as HERALD OFF. It is an OCCUPIED, SERVING seat.
 *
 * Kept as a fixture rather than a hand-written shape so the tests can only ever pass against
 * something the producer really sends.
 */
internal object MbFixture {

    const val LIVE_STATE_JSON = """
{
  "schema": "fleet-state/1",
  "poll_interval_s": 8,
  "hosts": [
    {
      "id": "gpu-host", "label": "gpu-host", "role": "primary", "reachable": true,
      "age_s": 10,
      "leaf": {
        "name": "unknown",
        "inferred_from": ":8081=- :8082=- :8083=- :8080=flashnext-uncapped",
        "known_leaves": ["chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"],
        "transition": null
      },
      "commands": {
        "flip": ["chat", "prod", "swarm", "pair", "dsv4f", "q38", "q38h"],
        "summon": ["herald"],
        "dismiss": true
      },
      "seats": [
        {"id": "worker", "label": "worker", "port": 8081, "state": "empty", "occupant": null,
         "busy": null, "age_s": 10, "herald": null},
        {"id": "senior", "label": "senior", "port": 8080, "state": "serving",
         "occupant": {"id": "flashnext-uncapped", "short": "flashnext-uncapped",
                      "short_display": "FLASHNEXT-UN"},
         "busy": true, "busy_slots": 1, "slots": 1, "age_s": 10, "herald": false},
        {"id": "worker2", "label": "worker2", "port": 8082, "state": "empty", "occupant": null,
         "busy": null, "age_s": 10, "herald": null},
        {"id": "worker3", "label": "worker3", "port": 8083, "state": "empty", "occupant": null,
         "busy": null, "age_s": 10, "herald": null}
      ],
      "aux": [
        {"id": "tts-pocket", "label": "tts-pocket", "port": 8093, "state": "empty", "age_s": 10},
        {"id": "npu-e4b", "label": "npu-e4b", "port": 8092, "state": "empty", "age_s": 10},
        {"id": "pcreate", "label": "pcreate", "port": 8188, "state": "empty", "age_s": 10}
      ]
    },
    {
      "id": "server", "label": "server", "role": "lifeline", "reachable": true,
      "age_s": 10, "leaf": null,
      "commands": {"flip": [], "summon": [], "dismiss": false},
      "seats": [
        {"id": "coder", "label": "coder", "port": 8084, "state": "serving",
         "occupant": {"id": "gemma4-12b", "short": "gemma4-12b", "short_display": "GEMMA12B"},
         "busy": false, "busy_slots": 0, "slots": 1, "age_s": 10}
      ],
      "aux": []
    },
    {
      "id": "router-5080", "label": "router-5080", "role": "bench", "reachable": false,
      "age_s": 7, "leaf": null,
      "commands": {"flip": [], "summon": [], "dismiss": false},
      "seats": [
        {"id": "router", "label": "router", "port": 8081, "state": "unreachable",
         "occupant": null, "busy": null, "age_s": 7}
      ],
      "aux": []
    },
    {
      "id": "laptop", "label": "laptop", "role": "agent-host", "reachable": true,
      "age_s": 4, "leaf": null,
      "commands": {"flip": [], "summon": [], "dismiss": false},
      "seats": [],
      "aux": [
        {"id": "hermes-shim", "label": "hermes-shim", "port": 8087, "state": "serving", "age_s": 4},
        {"id": "hermes-mcp", "label": "hermes-mcp", "port": 8088, "state": "serving", "age_s": 4}
      ]
    }
  ],
  "warnings": []
}
"""

    fun doc(): FleetDoc = FleetDocParser.parse(LIVE_STATE_JSON)

    fun host(id: String): FleetHost = doc().hosts!!.first { it.id == id }

    fun seat(hostId: String, seatId: String): FleetSeat = host(hostId).seats.first { it.id == seatId }
}
