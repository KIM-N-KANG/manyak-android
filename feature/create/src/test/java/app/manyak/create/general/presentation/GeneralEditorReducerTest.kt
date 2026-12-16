package app.manyak.create.general.presentation

import app.manyak.create.general.entity.GeneralSubmission
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralEditorReducerTest {
    @Test
    fun a_finished_request_keeps_an_unknown_or_unrecorded_submission_locked() {
        val loaded = GeneralEditorState(loading = false)
        val unknown =
            loaded.after(
                GeneralEditorEvent.Uncertain,
                GeneralEditorEvent.Busy(true),
                GeneralEditorEvent.Busy(false),
            )
        val unrecorded =
            loaded.after(
                GeneralEditorEvent.AcceptanceRecord(true),
                GeneralEditorEvent.Busy(true),
                GeneralEditorEvent.Busy(false),
                GeneralEditorEvent.Review(GeneralSubmission("submission", "REJECTED"), emptyMap()),
            )

        assertFalse(unknown.inputsEnabled)
        assertFalse(unrecorded.inputsEnabled)
        assertTrue(unrecorded.after(GeneralEditorEvent.AcceptanceRecord(false)).inputsEnabled)
    }

    private fun GeneralEditorState.after(vararg events: GeneralEditorEvent) =
        events.fold(this) { state, event -> reduceGeneralEditor(state, event) }
}
