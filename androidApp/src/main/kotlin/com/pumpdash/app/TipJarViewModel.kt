package com.pumpdash.app

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.pumpdash.core.tips.TipJar
import com.pumpdash.core.tips.TipOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

/** One tip as the Tip Jar shows it: the shared option and Google Play's price for this user. */
data class TipProduct(val option: TipOption, val price: String)

sealed interface TipCatalog {
    data object Loading : TipCatalog
    data class Ready(val products: List<TipProduct>) : TipCatalog
    /** Play is unreachable, billing is unsupported on this device, or no tip is set up in Play Console. */
    data object Unavailable : TipCatalog
}

enum class TipOutcome { Thanks, Pending, Failed }

data class TipJarState(
    val catalog: TipCatalog = TipCatalog.Loading,
    /** The product whose Play purchase sheet is open. */
    val purchasing: String? = null,
    val outcome: TipOutcome? = null,
)

/**
 * Settings > Tip Jar on Google Play.
 *
 * Every tip is a one-time product that is consumed as soon as Play reports it
 * purchased, so the same tip can be left again and nothing is ever unlocked.
 * Consuming also acknowledges it: Play refunds a purchase that is not
 * acknowledged within three days.
 *
 * A pending purchase (a payment method that settles later) is consumed when
 * it completes. Play reports that through [onPurchasesUpdated] while the app
 * is open, and through [reconcile] otherwise, which MainActivity runs on
 * resume while a pending tip is outstanding.
 *
 * Nothing here talks to Tandem or touches health data. Play's own sheet takes
 * the payment; the app only sees the product id and the purchase token.
 */
class TipJarViewModel(app: Application) : AndroidViewModel(app), PurchasesUpdatedListener {

    private val prefs = app.getSharedPreferences("tip_jar", Context.MODE_PRIVATE)

    private val client: BillingClient = BillingClient.newBuilder(app)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        // Play reconnects on its own after the service drops, so only the first connect is ours.
        .enableAutoServiceReconnection()
        .build()

    private val connectLock = Mutex()
    private var details: Map<String, ProductDetails> = emptyMap()

    private val _state = MutableStateFlow(TipJarState())
    val state: StateFlow<TipJarState> = _state

    /** The Tip Jar opened: load prices, and settle anything Play still holds for us. */
    fun open() {
        viewModelScope.launch {
            if (_state.value.catalog !is TipCatalog.Ready) loadProducts()
            settleOutstanding()
        }
    }

    fun retry() {
        _state.update { it.copy(catalog = TipCatalog.Loading) }
        viewModelScope.launch { loadProducts() }
    }

    fun dismissOutcome() = _state.update { it.copy(outcome = null) }

    /** The Tip Jar closed. A purchase still in Play's sheet keeps its outcome for when it returns. */
    fun leave() {
        if (_state.value.purchasing == null) dismissOutcome()
    }

    /** Opens Google Play's purchase sheet for one tip. */
    fun tip(activity: Activity, productId: String) {
        val product = details[productId] ?: return
        if (_state.value.purchasing != null) return
        // Billing Library 8+ supports several offers per one-time product; a tip has one.
        val offerToken = product.oneTimePurchaseOfferDetailsList?.firstOrNull()?.offerToken
        val params = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(product)
            .apply { if (offerToken != null) setOfferToken(offerToken) }
            .build()
        _state.update { it.copy(purchasing = productId, outcome = null) }
        val result = client.launchBillingFlow(
            activity,
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(params)).build(),
        )
        when (result.responseCode) {
            BillingResponseCode.OK -> Unit // Play's sheet is up; onPurchasesUpdated reports the result.
            // An earlier tip of this product was never consumed: settle it, then this one can go ahead.
            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _state.update { it.copy(purchasing = null) }
                viewModelScope.launch { settleOutstanding() }
            }
            else -> _state.update { it.copy(purchasing = null, outcome = TipOutcome.Failed) }
        }
    }

    /** MainActivity, on every resume: finish a pending tip that completed while the app was away. */
    fun reconcileIfPending() {
        if (prefs.getBoolean(KEY_PENDING, false)) viewModelScope.launch { settleOutstanding() }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingResponseCode.OK -> {
                _state.update { it.copy(purchasing = null) }
                purchases.orEmpty().filter(::isTip).forEach { purchase ->
                    viewModelScope.launch { handle(purchase) }
                }
            }
            BillingResponseCode.USER_CANCELED -> _state.update { it.copy(purchasing = null) }
            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _state.update { it.copy(purchasing = null) }
                viewModelScope.launch { settleOutstanding() }
            }
            else -> _state.update { it.copy(purchasing = null, outcome = TipOutcome.Failed) }
        }
    }

    override fun onCleared() {
        client.endConnection()
    }

    private suspend fun loadProducts() {
        if (!connect()) {
            _state.update { it.copy(catalog = TipCatalog.Unavailable) }
            return
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                TipJar.productIds.map { id ->
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(id)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                },
            )
            .build()
        val found: List<ProductDetails> = suspendCancellableCoroutine { cont ->
            client.queryProductDetailsAsync(params) { result, products ->
                val list = if (result.responseCode == BillingResponseCode.OK) products.productDetailsList else emptyList()
                if (cont.isActive) cont.resume(list)
            }
        }
        details = found.associateBy { it.productId }
        // The shared catalog decides the order and the names; Play only supplies the price.
        val products = TipJar.options.mapNotNull { option ->
            val price = details[option.productId]?.oneTimePurchaseOfferDetails?.formattedPrice
            price?.let { TipProduct(option, it) }
        }
        _state.update {
            it.copy(catalog = if (products.isEmpty()) TipCatalog.Unavailable else TipCatalog.Ready(products))
        }
    }

    /** Consumes every tip Play still holds as purchased, and notes any still pending. */
    private suspend fun settleOutstanding() {
        if (!connect()) return
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        val held: List<Purchase> = suspendCancellableCoroutine { cont ->
            client.queryPurchasesAsync(params) { result, purchases ->
                val list = if (result.responseCode == BillingResponseCode.OK) purchases else emptyList()
                if (cont.isActive) cont.resume(list)
            }
        }
        val tips = held.filter(::isTip)
        tips.forEach { handle(it) }
        if (tips.none { it.purchaseState == Purchase.PurchaseState.PENDING }) setPending(false)
    }

    private suspend fun handle(purchase: Purchase) {
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                if (consume(purchase)) {
                    _state.update { it.copy(outcome = TipOutcome.Thanks) }
                }
                // A failed consume is retried by the next settleOutstanding; Play keeps it until then.
            }
            Purchase.PurchaseState.PENDING -> {
                setPending(true)
                _state.update { it.copy(outcome = TipOutcome.Pending) }
            }
            else -> Unit
        }
    }

    private suspend fun consume(purchase: Purchase): Boolean {
        val params = ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
        // The pending flag is cleared only by settleOutstanding, from what Play itself still holds.
        return suspendCancellableCoroutine { cont ->
            client.consumeAsync(params) { result, _ ->
                if (cont.isActive) cont.resume(result.responseCode == BillingResponseCode.OK)
            }
        }
    }

    private suspend fun connect(): Boolean = connectLock.withLock {
        if (client.isReady) return@withLock true
        suspendCancellableCoroutine { cont ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    // With auto reconnection Play may call this again later; only the first answer is ours.
                    if (cont.isActive) cont.resume(result.responseCode == BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() {
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
    }

    private fun isTip(purchase: Purchase): Boolean = purchase.products.any { it in TipJar.productIds }

    private fun setPending(pending: Boolean) = prefs.edit { putBoolean(KEY_PENDING, pending) }

    private companion object {
        const val KEY_PENDING = "pending_tip"
    }
}
