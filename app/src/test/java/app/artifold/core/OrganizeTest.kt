package app.artifold.core

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OrganizeTest {
    private val server = MockWebServer()
    private lateinit var api: ApiClient

    private val pageJson = """{"id":"p1","title":"Hello","version":3,"owner":{"email":"a@x.test","name":"Ann"},
        "role":"owner","visibility":"team","pinned":true,"updated_at":"2026-12-07T10:00:00Z"""

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), MemoryTokenStore("t1"))
    }

    @After fun tearDown() = server.shutdown()

    private fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))

    @Test fun decodesTagsFolderAndDocKind() = runTest {
        enqueue("""{"pages":[$pageJson","tags":["kế hoạch","q4"],"folder_id":7,"kind":"doc"},$pageJson"}]}""")
        val pages = api.pageList(PageFilter()).pages
        assertEquals(listOf("kế hoạch", "q4"), pages[0].tags)
        assertEquals(7L, pages[0].folderId)
        assertEquals("Doc", pages[0].kindLabel)
        assertEquals(emptyList<String>(), pages[1].tags)
        assertNull(pages[1].folderId)
    }

    @Test fun tasksAndFormKindsHaveLabelsAndFilters() {
        assertEquals("Tasks", Page("p", "T", 1, Person("a@x.test"), Role.Owner, Visibility.Team, updatedAt = java.time.Instant.EPOCH, kind = "tasks").kindLabel)
        assertEquals("Form", Page("p", "T", 1, Person("a@x.test"), Role.Owner, Visibility.Team, updatedAt = java.time.Instant.EPOCH, kind = "form").kindLabel)
        assertEquals("Dashboard", Page("p", "T", 1, Person("a@x.test"), Role.Owner, Visibility.Team, updatedAt = java.time.Instant.EPOCH, kind = "dashboard").kindLabel)
        assertEquals("Database", Page("p", "T", 1, Person("a@x.test"), Role.Owner, Visibility.Team, updatedAt = java.time.Instant.EPOCH, kind = "db").kindLabel)
        assertTrue(PAGE_KINDS.containsAll(listOf("tasks" to "Tasks", "form" to "Form", "dashboard" to "Dashboard", "db" to "Database")))
    }

    @Test fun filterBuildsQuery() = runTest {
        enqueue("""{"pages":[]}""")
        api.pageList(PageFilter(tab = PageTab.All, q = "ke hoach", kind = "plain", tag = "q4", folder = 3))
        assertEquals("/api/v1/pages?tab=all&q=ke%20hoach&kind=plain&tag=q4&folder=3", server.takeRequest().path)
    }

    @Test fun reservedCharactersInQueryArePercentEncoded() = runTest {
        enqueue("""{"pages":[]}""")
        api.pageList(PageFilter(q = "c++ a&b=c/d#e?", tag = "x+y"))
        assertEquals("/api/v1/pages?tab=mine&q=c%2B%2B%20a%26b%3Dc%2Fd%23e%3F&tag=x%2By", server.takeRequest().path)
        assertEquals("c++ a&b=c/d#e?", PageFilter.parse(PageFilter(q = "c++ a&b=c/d#e?").encode()).q)
    }

    @Test fun savedViewQueryRoundTripsWithUnknownFields() = runTest {
        val f = PageFilter.parse("folder=2&kind=board&owner=a%40x.test&tab=team&updated_from=2026-12-01")
        assertEquals(PageTab.Team, f.tab)
        assertEquals("board", f.kind)
        assertEquals(2L, f.folder)
        enqueue("""{"pages":[]}""")
        api.pageList(f)
        assertEquals(
            "/api/v1/pages?tab=team&kind=board&folder=2&owner=a%40x.test&updated_from=2026-12-01",
            server.takeRequest().path,
        )
        assertEquals(f, PageFilter.parse(f.encode()))
    }

    @Test fun filterParseIgnoresBadValues() {
        val f = PageFilter.parse("tab=nope&folder=x&kind=")
        assertEquals(PageTab.Mine, f.tab)
        assertNull(f.folder)
        assertNull(f.kind)
        assertEquals("ke hoach", PageFilter.parse("q=ke+hoach&tag=k%E1%BA%BF").q)
        assertEquals("kế", PageFilter.parse("q=ke+hoach&tag=k%E1%BA%BF").tag)
    }

    @Test fun decodesFacets() = runTest {
        enqueue("""{"tags":[{"name":"q4","count":3}]}""")
        enqueue("""{"folders":[{"id":1,"name":"Dự án","parent_id":null,"can_manage":true},{"id":2,"name":"Con","parent_id":1,"can_manage":false}]}""")
        enqueue("""{"views":[{"id":5,"name":"Bảng của tôi","query":"kind=board&tab=mine"}]}""")
        assertEquals(listOf(Tag("q4", 3)), api.tags())
        val folders = api.folders()
        assertEquals(1L, folders[1].parentId)
        assertNull(folders[0].parentId)
        assertEquals("kind=board&tab=mine", api.views()[0].query)
        assertEquals("/api/v1/tags", server.takeRequest().path)
        assertEquals("/api/v1/folders", server.takeRequest().path)
        assertEquals("/api/v1/views", server.takeRequest().path)
    }

    @Test fun folderTreeNavigation() {
        val folders = listOf(Folder(1, "A"), Folder(2, "A1", 1), Folder(3, "B"))
        assertEquals(listOf(1L, 3L), childFolders(folders, null).map { it.id })
        assertEquals(listOf(2L), childFolders(folders, 1).map { it.id })
        assertEquals(1L, folders.first { it.id == 2L }.parentId)
    }
}
