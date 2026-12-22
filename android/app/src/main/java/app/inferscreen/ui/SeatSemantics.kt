package app.inferscreen.ui

/** The one place a seat/host state is classified as alarm / cannot-tell / deliberate-empty --
 *  every presenter renders THROUGH this, never re-derives its own classification, so two
 *  presenters cannot silently disagree about what a colour MEANS. A presenter may differ in
 *  ENCODING (topology vs motion vs area) -- it may never differ in SEMANTICS (owner ruling,
 *  2026-08-27 review of this slice: "a presenter is a different EXPRESSION of the same
 *  information -- never a different MEANING").
 *
 *  [seatClass] mirrors HostColumnBinder.toneColors' existing, shipped precedent exactly:
 *  UNREACHABLE and UNKNOWN are ALREADY one semantic category there (both map to the same
 *  `(inert, inertBody)` pair, documented as "never themed as an alarm colour in the shipped
 *  app"), so QUIET_FAULT merges them here too rather than inventing a fourth per-seat category. */
enum class SemanticClass { NORMAL, STALE, LOADING, DELIBERATE_EMPTY, QUIET_FAULT, ALARM, EXPECTED_ABSENT }

object SeatSemantics {

    /** The server's own word for "expected to be off": `hosts[].role`. Owner ruling 2026-08-30 --
     *  "5080 should be the one exception -- when it's red, I don't need to know constantly. The
     *  5080 is my gaming setup and I always won't be using it." The fleet doctrine already calls
     *  that host "a specialist bench, expected to be off almost always", so `bench` IS the rule;
     *  matching on host id or label instead would be exactly the hardcoding FleetHost.commands'
     *  KDoc forbids (a fleet with different leaves needs no client change). Only `bench` is
     *  expected-absent -- `lifeline` must still alarm when it is down -- and an unknown or absent
     *  role fails SAFE (alarms), because silencing a host we can't classify is the one error
     *  direction that loses information. */
    private const val EXPECTED_ABSENT_ROLE = "bench"

    /** The single place the [EXPECTED_ABSENT_ROLE] literal is compared, so no presenter can spell
     *  it differently. Case-insensitive: the role is producer text, not a client enum. */
    fun isExpectedAbsentRole(role: String?): Boolean =
        role?.trim()?.equals(EXPECTED_ABSENT_ROLE, ignoreCase = true) == true

    /** Per-seat classification. Deliberately has NO per-seat ALARM case: one seat not
     *  answering is a normal, everyday condition on this fleet (HostColumnBinder's own
     *  documented rule) -- it only escalates via [escalate], and only when the HOST itself is
     *  unreachable. */
    fun seatClass(tone: SeatTone): SemanticClass = when (tone) {
        SeatTone.NORMAL -> SemanticClass.NORMAL
        SeatTone.LOADING -> SemanticClass.LOADING
        SeatTone.STALE -> SemanticClass.STALE
        SeatTone.NEUTRAL -> SemanticClass.DELIBERATE_EMPTY
        SeatTone.UNREACHABLE, SeatTone.UNKNOWN -> SemanticClass.QUIET_FAULT
    }

    /** The one place a per-seat classification is allowed to become ALARM: a QUIET_FAULT seat
     *  whose HOST is itself unreachable escalates from "one seat not answering" (normal) to
     *  "this whole host is down" (a fault someone must repair) -- red because the HOST is
     *  unreachable, not because any one seat is. (The mockup's own red `ROUTER-5080` row is no
     *  longer an example of this: that host is the bench, and the ruling below is precisely that
     *  it must NOT read as an alarm.) NORMAL/STALE/
     *  LOADING/DELIBERATE_EMPTY never escalate: a host being down doesn't retroactively make an
     *  empty seat an emergency.
     *
     *  The one exception is [isExpectedAbsentRole]: a bench host's absence is the expected
     *  condition, so it lands on [SemanticClass.EXPECTED_ABSENT] instead -- visible, but not a
     *  fault someone must repair. [hostRole] has no default on purpose: the classification is
     *  wrong without it, and a default would let a new call site silently opt out of the ruling. */
    fun escalate(seatClass: SemanticClass, hostReachable: Boolean, hostRole: String?): SemanticClass = when {
        hostReachable || seatClass != SemanticClass.QUIET_FAULT -> seatClass
        isExpectedAbsentRole(hostRole) -> SemanticClass.EXPECTED_ABSENT
        else -> SemanticClass.ALARM
    }

    /** Which register a HOST's own name reads in. The hostname colour is derived from
     *  [app.inferscreen.model.FleetHost.reachable] by four presenters, none of which
     *  went through this object -- so the owner ruling would have fixed the jacks and left the
     *  name red. Classification (not colour) lives here for the same reason [seatClass] does;
     *  each presenter still maps it to its OWN tokens, which is expression, not meaning. */
    enum class HostNameClass { PRESENT, EXPECTED_ABSENT, ALARM }

    fun hostNameClass(hostReachable: Boolean, hostRole: String?): HostNameClass = when {
        hostReachable -> HostNameClass.PRESENT
        isExpectedAbsentRole(hostRole) -> HostNameClass.EXPECTED_ABSENT
        else -> HostNameClass.ALARM
    }

    /** [SemanticClass.EXPECTED_ABSENT] is deliberately NOT alarm -- which is also what takes the
     *  bench host back out of [app.inferscreen.ui.presence.rankHostForDetail]'s first
     *  place and out of `anyHostAlarm`'s gate, with no special case in the ranker itself. */
    fun isAlarm(c: SemanticClass): Boolean = c == SemanticClass.ALARM

    /** Never "deliberately empty" -- the honesty rule this whole app is built on (a missing
     *  reading is cannot-tell, never a fabricated value). A QUIET_FAULT/ALARM/EXPECTED_ABSENT
     *  classification (which is what an UNREACHABLE-or-UNKNOWN seat state produces) must never
     *  render identically to [SemanticClass.DELIBERATE_EMPTY]. EXPECTED_ABSENT is bound by this
     *  too: "expected to be off" is still a cannot-reach, not a seat someone left empty on
     *  purpose, so it earns its own quiet look rather than borrowing EMPTY's. */
    fun isDeliberateEmpty(c: SemanticClass): Boolean = c == SemanticClass.DELIBERATE_EMPTY
}
