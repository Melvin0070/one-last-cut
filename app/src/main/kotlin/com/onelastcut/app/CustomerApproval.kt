package com.onelastcut.app

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface CustomerPicture {
    data object Drawing : CustomerPicture
    data class Ready(val image: ImageBitmap, val source: PictureSource, val damaged: Boolean) : CustomerPicture

    /** Nothing was drawn, so the customer has seen nothing to agree to. */
    data object Failed : CustomerPicture
}

/**
 * Who holds the phone, and the pictures the customer looks at. It outlives a change of language, which recreates the
 * activity. The answers themselves go through [LiveOrders].
 */
internal class CustomerApproval(
    private val drawing: CoroutineDispatcher = Dispatchers.Default,
    private val draw: (LiveTicket, List<Outline>, Bitmap?) -> LayoutPicture? = ::layoutPicture,
) : ViewModel() {
    /** Everything the pictures of one order depend on. */
    private data class Subject(
        val ticketId: String,
        val input: TapeInput,
        val photo: OrderPhoto?,
        val scan: ClothScan?,
        val layouts: Map<Int, List<Outline>>,
    )

    var visit by mutableStateOf<CustomerVisit?>(null)
        private set
    private val drawn = mutableStateMapOf<Int, CustomerPicture>()
    private var subject: Subject? = null
    private var job: Job? = null

    /** Called whenever the order moves, so a visit never outlasts the steps it belongs to. */
    fun follow(ticket: LiveTicket?) {
        val settled = visit?.takeIf { it.ticketId == ticket?.id }?.settled(checkNotNull(ticket).step)
        visit = settled?.takeIf { customerScreen(checkNotNull(ticket), it) != null }
        if (ticket == null || customerScreen(ticket, visit) == null) forget()
    }

    fun handOver(ticket: LiveTicket, language: String) {
        if (visit?.ticketId != ticket.id) visit = CustomerVisit(ticket.id, language)
    }

    fun arrive(ticket: LiveTicket, language: String) {
        handOver(ticket, language)
        move { copy(place = CustomerVisit.Place.WITH_CUSTOMER, looking = null) }
    }

    fun look(index: Int?) = move { copy(looking = index) }

    fun shown(language: String?) = move { copy(shownIn = language) }

    fun refusing(index: Int?) = move { copy(refusing = index, looking = null) }

    fun handBack() = move { copy(place = CustomerVisit.Place.HAND_BACK) }

    fun returnToChoices() = move { copy(place = CustomerVisit.Place.WITH_CUSTOMER, looking = null) }

    fun leave() {
        visit = null
    }

    fun interrupted() = move { interrupted() }

    private fun move(change: CustomerVisit.() -> CustomerVisit) {
        visit = visit?.change()
    }

    fun picture(index: Int): CustomerPicture = drawn[index] ?: CustomerPicture.Drawing

    /** Draws each layout once, starting while the phone is still being handed over. */
    fun prepare(ticket: LiveTicket, layouts: Map<Int, List<Outline>>, photo: Bitmap?) {
        val next = Subject(ticket.id, ticket.input, ticket.photo, ticket.scan, layouts)
        if (next == subject) return
        forget()
        subject = next
        job = viewModelScope.launch {
            for ((index, pieces) in layouts) {
                drawn[index] = withContext(drawing) {
                    Stages.time(Stage.DRAW) { attempt(ticket, pieces, photo) }
                }
            }
        }
    }

    private fun attempt(ticket: LiveTicket, pieces: List<Outline>, photo: Bitmap?): CustomerPicture = try {
        draw(ticket, pieces, photo)
            ?.let { CustomerPicture.Ready(it.image.asImageBitmap(), it.source, it.damaged) }
            ?: CustomerPicture.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        CustomerPicture.Failed
    } catch (_: OutOfMemoryError) {
        CustomerPicture.Failed
    }

    fun drawAgain(ticket: LiveTicket, layouts: Map<Int, List<Outline>>, photo: Bitmap?) {
        forget()
        prepare(ticket, layouts, photo)
    }

    private fun forget() {
        job?.cancel()
        job = null
        subject = null
        drawn.clear()
    }
}
