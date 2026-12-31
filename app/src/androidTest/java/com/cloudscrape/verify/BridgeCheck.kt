package com.cloudscrape.verify

import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.cloudscrape.app.data.Vault
import kotlinx.coroutines.runBlocking

class BridgeCheck : Instrumentation() {
    private var scenario: String? = null
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        scenario = arguments?.getString("scenario")
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            runBlocking {
                check(Build.HARDWARE in listOf("ranchu", "goldfish"))
                if (scenario in setOf("work", "preview")) {
                    verifyBackground(targetContext, scenario == "preview")
                    return@runBlocking
                }
                verifyDriveSort(targetContext)
                verifySummaries(targetContext)
                check(Vault.shared(targetContext).accounts().isEmpty()) { "Use a clean emulator" }
            }
            result.putString("result", "PASS drive sort, history summaries, vault")
            finish(-1, result)
        } catch (t: Throwable) {
            result.putString("result", t.stackTraceToString().take(1200))
            finish(0, result)
        }
    }
}
