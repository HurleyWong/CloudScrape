package com.cloudscrape.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cloudscrape.app.data.AiCheck
import com.cloudscrape.app.data.Keys
import com.cloudscrape.app.data.TmdbCheck
import com.cloudscrape.app.data.checkAi
import com.cloudscrape.app.data.checkTmdb
import com.cloudscrape.app.domain.Rules
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Scoped to the settings route. No credentials in navigation arguments or saved instance state. */
internal class SettingsEditor(private var savedRules: Rules, private var savedKeys: Keys) : ViewModel() {
    val rules = mutableStateOf(savedRules)
    val keys = mutableStateOf(savedKeys)
    val checking = mutableStateOf(false)
    val result = mutableStateOf<TmdbCheck?>(null)
    val checkingAi = mutableStateOf(false)
    val aiResult = mutableStateOf<AiCheck?>(null)
    private var test: Job? = null
    private var aiTest: Job? = null

    fun sync(current: Rules, credentials: Keys) {
        if (savedRules != current) {
            savedRules = current
            rules.value = current
        }
        if (savedKeys != credentials) {
            savedKeys = credentials
            if (credentials.tmdb != keys.value.tmdb) resetTest()
            if (credentials.ai != keys.value.ai || credentials.endpoint != keys.value.endpoint || credentials.model != keys.value.model) resetAiTest()
            keys.value = credentials
        }
    }

    fun editTmdb(text: String) {
        resetTest()
        keys.value = keys.value.copy(tmdb = text.trim())
    }

    fun editAi(next: Keys) {
        resetAiTest()
        keys.value = next
    }

    private fun resetTest() {
        test?.cancel()
        result.value = null
        checking.value = false
    }

    private fun resetAiTest() {
        aiTest?.cancel()
        aiResult.value = null
        checkingAi.value = false
    }

    fun testConnection() {
        val credential = keys.value.tmdb
        if (checking.value || credential.isBlank()) return
        checking.value = true
        result.value = null
        test = viewModelScope.launch {
            val response = checkTmdb(credential)
            if (credential == keys.value.tmdb) result.value = response
            checking.value = false
        }
    }

    fun testAiConnection() {
        val snapshot = keys.value
        if (checkingAi.value || snapshot.ai.isBlank()) return
        checkingAi.value = true
        aiResult.value = null
        aiTest = viewModelScope.launch {
            val response = checkAi(snapshot)
            if (snapshot == keys.value) aiResult.value = response
            checkingAi.value = false
        }
    }
}
