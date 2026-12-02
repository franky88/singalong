package com.singalong.core

const val EQ_LIMIT_DB = 6

data class EqualizerSettings(val bassDb: Int = 0, val midDb: Int = 0, val trebleDb: Int = 0) {
    init {
        require(bassDb in -EQ_LIMIT_DB..EQ_LIMIT_DB && midDb in -EQ_LIMIT_DB..EQ_LIMIT_DB && trebleDb in -EQ_LIMIT_DB..EQ_LIMIT_DB) {
            "Equalizer levels must be between -$EQ_LIMIT_DB and +$EQ_LIMIT_DB dB."
        }
    }
}
