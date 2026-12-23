package io.github.koyatofu.astr.ui.timetable

import io.github.koyatofu.astr.data.timetable.Timetable
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.quietEntry
import io.github.koyatofu.astr.remote.RemoteFixture
import io.github.koyatofu.astr.ui.TRY_AGAIN
import java.time.DayOfWeek
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TimetableViewModelTest {
    private val x = RemoteFixture()
    private val vm by lazy {
        TimetableViewModel(x.user, x.timetables, x.quietParts.calculator, x.clock)
    }
    private val ui get() = vm.uiState.value

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    // region 時間割の画面

    /**
     * 番号：TEST-QUIET-15
     * 確かめること：予定と例外日が並び、窓で足す、直す、消すができること。
     * 成功の条件：保存できたら窓が閉じて一覧が変わる。おとといの例外日は出ない。
     */
    @Test
    fun entriesAndExceptions_areShownAndEdited() = runTest {
        x.timetables.saved.value =
            Timetable(exceptions = setOf(DAY.plusDays(3), DAY, DAY.minusDays(2)))
        assertEquals(listOf(DAY, DAY.plusDays(3)), ui.exceptions)
        assertTrue(checkNotNull(ui.entries).isEmpty())

        vm.onEdit(null)
        vm.onEditingChanged(NEW_ENTRY.copy(days = setOf(DayOfWeek.MONDAY)))
        vm.onSave()
        assertNull(ui.editing)
        val entry = checkNotNull(ui.entries).single()

        vm.onEdit(entry)
        vm.onDeleteClick()
        assertTrue(ui.confirmingDelete)
        vm.onDeleteConfirm()
        assertNull(ui.editing)
        assertTrue(checkNotNull(ui.entries).isEmpty())

        vm.onRemoveException(DAY)
        assertEquals(listOf(DAY.plusDays(3)), ui.exceptions)
        vm.onAddException(DAY)
        assertEquals(listOf(DAY, DAY.plusDays(3)), ui.exceptions)
    }

    /**
     * 番号：TEST-QUIET-15
     * 確かめること：断られた理由と、失敗と、読めないことが画面に出ること。
     * 成功の条件：窓は開いたままで理由が出て、閉じると消える。
     */
    @Test
    fun problems_areShown() = runTest {
        vm.onEdit(null)
        vm.onSave()
        assertNotNull(ui.editing)
        assertEquals("できなかったよ（曜日がない）", ui.problem)
        x.timetables.failWrites = true
        vm.onEditingChanged(quietEntry("09:00", "10:00"))
        vm.onSave()
        assertEquals(TRY_AGAIN, ui.problem)
        vm.onEditDismiss()
        assertNull(ui.problem)

        x.timetables.failReads = true
        val other = TimetableViewModel(x.user, x.timetables, x.quietParts.calculator, x.clock)
        assertTrue(other.uiState.value.readFailed)
    }

    // endregion
}
