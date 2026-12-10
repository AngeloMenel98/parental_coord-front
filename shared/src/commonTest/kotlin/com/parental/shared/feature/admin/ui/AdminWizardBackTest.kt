package com.parental.shared.feature.admin.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * S1 · el back del sistema en el wizard de vínculo debe imitar al botón «‹»:
 * dentro de un paso retrocede al anterior; en el primero cierra el wizard.
 * La decisión vive en una única función para que gesto y botón no diverjan.
 */
class AdminWizardBackTest {

    @Test
    fun `back on the first step closes the wizard`() {
        assertFalse(adminWizardBackPopsStep(0))
    }

    @Test
    fun `back inside a step pops to the previous step`() {
        assertTrue(adminWizardBackPopsStep(1))
        assertTrue(adminWizardBackPopsStep(2))
    }
}
