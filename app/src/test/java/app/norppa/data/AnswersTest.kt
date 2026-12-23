package app.norppa.data

import app.norppa.data.remote.Answers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnswersTest {
    private var now = 0L
    private var asked = 0
    private val answers = Answers(CoroutineScope(Dispatchers.Unconfined), most = 2) { now }

    private suspend fun ask(key: String = "a", answer: String? = "x") = answers.get(key, 1_000) { asked++; answer }

    @Test fun `an answer is reused until it is old`() = runBlocking {
        assertEquals(listOf("x", "x"), listOf(ask(), ask()))
        assertEquals(1, asked)
        now = 1_000
        ask()
        assertEquals(2, asked)
    }

    @Test fun `no answer is not kept, and a failure is no answer`() = runBlocking {
        assertNull(ask(answer = null))
        assertNull(answers.get<String>("a", 1_000) { error("down") })
        assertEquals("x", ask())
    }

    @Test fun `asking twice at once is one request, even when the first one leaves`() = runBlocking {
        val gate = CompletableDeferred<String>()
        val first = launch { answers.get("a", 1_000) { asked++; gate.await() } }
        yield()
        val second = async { answers.get("a", 1_000) { asked++; "other" } }
        yield()
        first.cancelAndJoin()
        gate.complete("x")
        assertEquals("x", second.await())
        assertEquals(1, asked)
    }

    @Test fun `what was forgotten on its way is not kept`() = runBlocking {
        val gate = CompletableDeferred<String>()
        val old = async { answers.get("a", 1_000) { gate.await() } }
        yield()
        answers.forget("a")
        gate.complete("old")
        assertEquals("old", old.await())
        assertEquals("new", ask(answer = "new"))
    }

    @Test fun `the least used goes first`() = runBlocking {
        ask("a"); ask("b"); ask("a"); ask("c")
        asked = 0
        ask("a")
        assertEquals(0, asked)
        ask("b")
        assertEquals(1, asked)
    }
}
