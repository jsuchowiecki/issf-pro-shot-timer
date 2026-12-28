package com.proshottimer.ui.review

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.service.PendingSeries

/** A review in progress: the corrected series, what can be undone, and which shot is selected. */
internal class ReviewDraft(val heard: PendingSeries) {
    var current by mutableStateOf(heard)
    var selected by mutableIntStateOf(-1)
    val undoStack = mutableStateListOf<Pair<List<CorrectedShot>, List<CorrectedShot>>>()

    /** Saving takes a moment; a second tap in it would store the series twice. */
    var closing by mutableStateOf(false)
}

/**
 * Keeps the draft when the activity is recreated (dark mode, text size): the
 * series itself waits in the session manager, so its corrections must not be
 * lost either.
 */
internal class ReviewDraftHolder : ViewModel() {
    private var draft: ReviewDraft? = null

    /** The draft for [pending]; a new one when that is another series than last time. */
    fun of(pending: PendingSeries): ReviewDraft =
        draft?.takeIf { it.heard === pending } ?: ReviewDraft(pending).also { draft = it }
}
