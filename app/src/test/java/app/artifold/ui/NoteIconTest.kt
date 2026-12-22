package app.artifold.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AssignmentInd
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Publish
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
        assertEquals(Icons.Outlined.EditNote, noteIcon("suggest"))
        assertEquals(Icons.Outlined.Publish, noteIcon("version"))
        assertEquals(Icons.Outlined.GroupAdd, noteIcon("audience"))
        assertEquals(Icons.Outlined.AutoDelete, noteIcon("retention"))
        assertEquals(Icons.Outlined.Bolt, noteIcon("automation"))
        assertNull(noteIcon("mention"))
    }
}
