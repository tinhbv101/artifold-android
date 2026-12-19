package app.artifold.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AssignmentInd
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.RateReview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteIconTest {
    @Test fun taskAndReviewNoticesHaveIcons() {
        assertEquals(Icons.Outlined.AssignmentInd, noteIcon("assign"))
        assertEquals(Icons.Outlined.Event, noteIcon("due"))
        assertEquals(Icons.Outlined.RateReview, noteIcon("review_request"))
        assertEquals(Icons.AutoMirrored.Outlined.FactCheck, noteIcon("review_decision"))
        assertNull(noteIcon("mention"))
    }
}
