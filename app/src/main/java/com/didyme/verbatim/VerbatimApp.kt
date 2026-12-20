package com.didyme.verbatim

import android.app.Application
import com.didyme.verbatim.data.Prefs

/** Au démarrage du processus (appli, service ou téléchargement) : la langue de l'interface. */
class VerbatimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Lang.set(Lang.parse(Prefs.get(this).settings.value.uiLang))
    }
}
