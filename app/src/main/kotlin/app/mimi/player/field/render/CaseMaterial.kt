package app.mimi.player.field.render

/**
 * Shared physical proportions and finish of the jewel case. Distances are in case-width units, z towards the viewer
 * with the lid's outer face at LID_TOP. Values match the O1 reference prototype (MIMI-3.1.0-CD盒开启.html).
 */
internal object CaseMaterial {
    // Proportions: a real 142 × 125 × 10.4 mm case, drawn ~35% thicker so the edges read at phone size.
    const val HEIGHT = .88f                 // case height / width
    const val HINGE = .062f                 // spine hinge strip
    const val LID_TOP = .006f               // lid outer face
    const val LID_BACK = -.018f             // lid inner face: .024 thick, front plate plus walls
    const val TRAY_FRONT = -.020f           // rim top, .002 below the lid
    const val TRAY_BACK = -.092f            // tray back: .072 thick
    const val BOOKLET = .845f               // 120 mm booklet, held inside the lid
    const val DISC_DIAMETER = .845f         // 120 mm disc
    const val DISC_CENTER_X = .531f         // disc centre from the spine: the middle of the space beside the hinge
    const val DISC_LIFT = .16f              // how far `raised` lifts the disc out of the tray

    // Lid: smoked polycarbonate (n = 1.58).
    const val LID_F0 = .05f                 // Schlick F0 for n = 1.58
    const val GLASS_OPACITY = .055f          // face-on share of SMOKE; rises to 1 edge-on (fresnel)
    const val EDGE_ALPHA = .55f             // the lid's thickness glows: light piped through the edge
    const val RIM_WIDTH = .006f             // bright line where the plate meets its walls
    const val SPEC_POWER = 300f             // tight highlight that sweeps the plate as the lid turns
    const val SMOKE = 0x8c59606eL           // dark theme uses the same hue; alpha carries the smoke
    const val SMOKE_LIGHT = 0x8cd9dde6L

    // Tray and spine card.
    const val TRAY = 0xff161618L            // black polystyrene
    const val TRAY_GLOSS = .045f            // tray F0
    const val SPINE = 0xffebe1cfL

    // Light: the field's key, so the case keeps the room's shadow direction. normalize(-.45, .9, .55).
    const val KEY_X = -.45f
    const val KEY_Y = .9f
    const val KEY_Z = .55f
    const val CONTACT = .5f                 // contact shadow alpha at rest: CONTACT * exp(-CONTACT_FALLOFF * h)
    const val CONTACT_FALLOFF = 6f
    const val PENUMBRA = .30f               // soft shadow: PENUMBRA / (1 + PENUMBRA_FALLOFF * h), grows PENUMBRA_GROW * h
    const val PENUMBRA_FALLOFF = .9f
    const val PENUMBRA_GROW = .7f

    // Staging (multiplied by the CaseMotion springs).
    const val LIFT_Y = .34f                 // lift: straight up
    const val LIFT_TOWARD = .12f            // lift: towards the camera
    const val LIFT_TILT = -.12f             // lift: tip back, radians
    const val ARC = .12f                    // turn: the path bows upward by ARC * sin(pi * turn)
    const val PRESENT_Y = .40f
    const val PRESENT_WIDTH = .78f
    const val PRESENT_YAW = .279f
    const val PITCH = .14f
    const val SPREAD_X = .47f
    const val SPREAD_Y = .37f
    const val SPREAD_WIDTH = .43f
    const val SPREAD_YAW = -.175f
    const val FOV = 30f
    const val RECEDE_BACK = 1.4f
    const val RECEDE_DROP = .35f
    const val DIM = .45f
    const val FOG_PULL = .45f
    const val HUD_DROP = 56f
    const val RETREAT = .07f                // retreat: field scale-down behind the case
    const val RETREAT_PUSH = .18f           // retreat: neighbours give way, world units (front rows forward, other lanes outward)
    const val RETREAT_LEAN = .15f           // retreat: front rows lean this much further, radians
    const val DOLLY = .035f                 // retreat: camera push-in
    const val SPIN_RAD_S = 3.49f            // 33⅓ rpm; `spin` is the fraction of this
}
