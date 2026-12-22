package app.artifold.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.ViewKanban
import app.artifold.R
import app.artifold.core.Page
import app.artifold.core.Person
import app.artifold.core.Role
import app.artifold.core.Visibility
import app.artifold.widget.PinsWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ThumbnailsTest {
    private fun page(kind: String?, thumbUrl: String?) = Page(
        id = "p1", title = "T", version = 2, owner = Person("a@x.com", "Ann"), role = Role.Owner,
        visibility = Visibility.Private, updatedAt = Instant.EPOCH, thumbUrl = thumbUrl, kind = kind, thumbRev = 7,
    )

    @Test fun livePageWithThumbShowsImageNotIcon() =
        assertNull(thumbIcon(page("board", "https://c.example.com/t/p1/_thumb.jpg")))

    @Test fun livePageWithoutThumbShowsKindIcon() =
        assertEquals(Icons.Outlined.Draw, thumbIcon(page("board", null)))

    @Test fun plainPageWithoutThumbShowsArticleIcon() =
        assertEquals(Icons.AutoMirrored.Outlined.Article, thumbIcon(page(null, null)))

    @Test fun docPageWithoutThumbShowsDocIcon() =
        assertEquals(Icons.Outlined.Description, thumbIcon(page("doc", null)))

    @Test fun tasksAndFormPagesWithoutThumbShowKindIcons() {
        assertEquals(Icons.Outlined.ViewKanban, thumbIcon(page("tasks", null)))
        assertEquals(Icons.Outlined.Dashboard, thumbIcon(page("dashboard", null)))
        assertEquals(Icons.Outlined.Storage, thumbIcon(page("db", null)))
        assertEquals(R.drawable.ic_kind_db, PinsWidget.icon("db"))
        assertEquals(R.drawable.ic_kind_dashboard, PinsWidget.icon("dashboard"))
        assertEquals(Icons.AutoMirrored.Outlined.ListAlt, thumbIcon(page("form", null)))
    }
}
