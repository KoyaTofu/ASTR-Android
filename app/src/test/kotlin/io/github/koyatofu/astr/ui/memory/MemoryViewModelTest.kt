package io.github.koyatofu.astr.ui.memory

import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.remote.RemoteFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {
    private val x = RemoteFixture()
    private val vm by lazy { MemoryViewModel(x.user, x.memories, x.conversations, x.settings) }
    private val ui get() = vm.uiState.value

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun say(sessionId: Long, text: String) = x.conversations.addMessage(
        NewMessage(
            sessionId,
            x.clock.now(),
            Speaker.USER,
            InputKind.TEXT,
            text,
            MessageStatus.OK
        )
    )

    // region 記憶の画面

    /**
     * 番号：TEST-MEM-12
     * 確かめること：覚えていることを、窓で直す、消すができること。
     * 成功の条件：断られたら窓が開いたまま理由が出る。できたら窓が閉じて一覧が変わる。
     */
    @Test
    fun memories_areEditedAndDeleted() = runTest {
        x.memories.add(MemoryCategory.BASIC, "一", x.clock.now())
        x.memories.add(MemoryCategory.GOAL, "二", x.clock.now())
        assertEquals(Shelf.ABOUT_YOU, ui.shelf)
        val first = checkNotNull(ui.memories).first()

        vm.onEdit(first)
        vm.onEditingChanged(checkNotNull(ui.editing).copy(text = "二"))
        vm.onSave()
        assertEquals("できなかったよ（もう覚えている）", ui.problem)
        assertNotNull(ui.editing)
        vm.onEditingChanged(checkNotNull(ui.editing).copy(text = "いち"))
        vm.onSave()
        assertNull(ui.problem)
        assertNull(ui.editing)
        assertEquals("いち", ui.memories?.first()?.text)

        vm.onEdit(first)
        vm.onDeleteClick()
        assertTrue(ui.confirmingDelete)
        assertEquals(2, ui.memories?.size)
        vm.onDeleteConfirm()
        assertFalse(ui.confirmingDelete)
        assertEquals(listOf("二"), ui.memories?.map { it.text })
    }

    /**
     * 番号：TEST-MEM-12
     * 確かめること：議事録の棚から会話を開き、消せること。
     * 成功の条件：今日の会話は理由つきで断られて開いたまま。昨日の会話は消えて一覧に戻る。
     */
    @Test
    fun transcripts_areOpenedAndDeleted() = runTest {
        val yesterday = x.conversations.currentSession(DAY.minusDays(1)).getOrThrow().id
        say(yesterday, "昨日の話")
        val today = x.conversations.currentSession(DAY).getOrThrow().id
        say(today, "今日の話")
        vm.onShelf(Shelf.TRANSCRIPTS)
        val sessions = checkNotNull(ui.sessions)
        assertEquals(listOf(today, yesterday), sessions.map { it.id })

        vm.onOpenTranscript(sessions.first())
        assertEquals("今日の話", ui.transcript?.messages?.single()?.text)
        vm.onDeleteClick()
        vm.onDeleteConfirm()
        assertEquals("できなかったよ（続いている会話は、日が変わってから消せる）", ui.problem)
        assertNotNull(ui.transcript)
        vm.onCloseTranscript()
        assertNull(ui.problem)

        vm.onOpenTranscript(sessions.last())
        vm.onDeleteClick()
        vm.onDeleteConfirm()
        assertNull(ui.transcript)
        assertEquals(listOf(today), ui.sessions?.map { it.id })
    }

    /**
     * 番号：TEST-MEM-12
     * 確かめること：覚えていることを読めないとき、「何も覚えていない」ように見せないこと。
     * 成功の条件：読めなかった印が付き、一覧は空の一覧にならない。
     */
    @Test
    fun unreadableMemories_areShownAsFailure() = runTest {
        x.memories.failReads = true
        assertTrue(ui.memoriesFailed)
        assertNull(ui.memories)
        vm.onShelf(Shelf.DIARY)
        assertEquals(Shelf.DIARY, ui.shelf)
        assertFalse(ui.sessionsFailed)
    }

    // endregion
}
