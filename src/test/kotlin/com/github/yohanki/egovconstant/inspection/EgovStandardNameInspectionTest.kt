package com.github.yohanki.egovconstant.inspection

import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase

/**
 * The inspection over real Java PSI.
 *
 * [com.github.yohanki.egovconstant.naming.NameComplianceTest] covers what counts as standard; this
 * covers where the inspection chooses to say so, which is the part that decides whether it is useful
 * or merely loud.
 */
class EgovStandardNameInspectionTest : LightJavaCodeInsightFixtureTestCase() {

    override fun setUp() {
        super.setUp()
        // The inspection never builds the index itself -- it runs in a highlighting pass -- so a test
        // that did not warm it would silently assert nothing.
        DictionaryService.getInstance().indexBlocking()
        myFixture.enableInspections(EgovStandardNameInspection::class.java)
    }

    fun testFlagsAFieldSpelledWithAnEnglishWord() {
        val warnings = warningsFor("class A { private String userName; }")
        assertSize(1, warnings)
        assertTrue(warnings.single(), warnings.single().contains("userNm"))
    }

    fun testOffersTheRenameAsAQuickFix() {
        myFixture.configureByText("A.java", "class A { private String user<caret>Name; }")
        val fix = myFixture.getAllQuickFixes().firstOrNull { it.text.contains("userNm") }
        assertNotNull("no quick fix offered", fix)
        myFixture.launchAction(fix!!)
        myFixture.checkResult("class A { private String userNm; }")
    }

    /** Renaming updates usages, which is the whole reason the fix is a refactoring and not an edit. */
    fun testTheQuickFixUpdatesUsages() {
        myFixture.configureByText(
            "A.java",
            "class A { private String user<caret>Name; String get() { return userName; } }",
        )
        myFixture.launchAction(myFixture.getAllQuickFixes().first { it.text.contains("userNm") })
        myFixture.checkResult("class A { private String userNm; String get() { return userNm; } }")
    }

    fun testLeavesAStandardNameAlone() {
        assertEmpty(warningsFor("class A { private String userNm; }"))
    }

    /** One unrecognized token and the name is not this dictionary's business. */
    fun testLeavesOrdinaryCodeAlone() {
        assertEmpty(warningsFor("class A { private String httpClientName; }"))
    }

    /** A variable named after its type holds a reference, not a data value. */
    fun testLeavesAVariableNamedAfterItsTypeAlone() {
        assertEmpty(
            warningsFor(
                """
                class UserService {}
                class A { private UserService userService; }
                """.trimIndent()
            )
        )
    }

    /** A single standard word is no evidence that a standard term was being composed. */
    fun testLeavesASingleWordNameAlone() {
        assertEmpty(warningsFor("class A { private String name; }"))
    }

    /** Method and class names are out of scope: the standard describes data, not behaviour. */
    fun testLeavesMethodNamesAlone() {
        assertEmpty(warningsFor("class A { String userName() { return null; } }"))
    }

    private fun warningsFor(text: String): List<String> {
        myFixture.configureByText("A.java", text)
        return myFixture.doHighlighting()
            .filter { it.description != null && it.description.contains("standard") }
            .map { it.description }
    }
}
