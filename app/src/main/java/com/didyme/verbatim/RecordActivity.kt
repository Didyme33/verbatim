package com.didyme.verbatim

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Une autre appli de la famille demande un enregistrement (Android vérifie sa signature avant d'ouvrir cette étape).
 * L'ordre passe par une variable et non par l'intention : [MainActivity], ouverte à toutes les applis, ne le croirait pas.
 */
class RecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        asked = true
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private var asked = false
        /** Vrai une seule fois par demande. */
        fun take() = asked.also { asked = false }
    }
}
