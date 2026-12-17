package app.artifold.push

import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskAwaitTest {
    @Test fun cancelledTaskFailsWithAPlainException() = runBlocking {
        val e = runCatching { Tasks.forCanceled<String>().await() }.exceptionOrNull()
        // Not a CancellationException, so a best-effort caller can swallow it and carry on.
        assertTrue(e is IllegalStateException)
        assertFalse(e is CancellationException)
    }

    @Test fun resultAndFailurePassThrough() = runBlocking {
        assertEquals("tok", Tasks.forResult("tok").await())
        val e = runCatching { Tasks.forException<String>(IllegalArgumentException("x")).await() }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
    }
}
