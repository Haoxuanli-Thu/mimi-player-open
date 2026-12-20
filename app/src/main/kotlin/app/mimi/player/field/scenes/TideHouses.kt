package app.mimi.player.field.scenes

internal object TideHouses {
    /** FNV-1a over the work name. Stable across launches and across catalogue changes. */
    fun variant(name:String):Int {
        var h=0x811c9dc5.toInt()
        for(ch in name){ h=h xor ch.code; h*=0x01000193 }
        h=h xor (h ushr 15)
        return h and 0x7fffffff
    }
}

internal fun hash(i:Int):Double {
    var x=i*0x27d4eb2d
    x=x xor (x ushr 15); x*=0x2c1b3c6d; x=x xor (x ushr 12)
    return (x and 0xffffff)/16777216.0
}

