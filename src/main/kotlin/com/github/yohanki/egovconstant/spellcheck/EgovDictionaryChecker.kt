package com.github.yohanki.egovconstant.spellcheck

import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.openapi.project.Project
import com.intellij.spellchecker.dictionary.DictionaryChecker

/**
 * Stops the IDE from flagging standard abbreviations as typos.
 *
 * A name built from this dictionary is, by construction, not an English word: `userNm`, `regYmd`,
 * `bplcSeCd`. The spell checker splits an identifier into words and underlines each one it does not
 * recognize, so following the standard meant living with a wavy yellow line under every name the plugin
 * suggested -- and the only ways out were suppressing the inspection or adding words to the IDE dictionary
 * one at a time.
 *
 * Answering through [DictionaryChecker] rather than contributing a word list keeps this in step with the
 * user's own imported entries automatically, and costs one hash lookup per word.
 */
class EgovDictionaryChecker : DictionaryChecker {

    override fun isCorrect(project: Project, word: String): Boolean {
        if (!EgovSettings.getInstance().spellcheckerEnabled) return false
        // Never builds the index: this runs inside a highlighting pass, and a word is simply not
        // recognized until the dictionary is loaded.
        val index = DictionaryService.getInstance().indexIfReady() ?: return false
        return index.isKnownWord(word)
    }
}
