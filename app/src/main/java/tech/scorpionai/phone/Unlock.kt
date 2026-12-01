package tech.scorpionai.phone

import android.app.Activity
import android.content.SharedPreferences
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * The one-time purchase of the Google Play build that unlocks downloading the models other than the free one. The price is set in the Play
 * Console, not here. In the other builds (from the website) everything is unlocked and none of this is used.
 */
class Unlock(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val onChange: () -> Unit,
) {
    companion object {
        const val PRODUCT_ID = "tech.scorpionai.phone.unlock"
    }

    /** True once the purchase is made (remembered, so it works offline); always true outside the Google Play build. */
    var unlocked: Boolean = !BuildConfig.STORE || prefs.getBoolean("unlocked", false)
        private set

    /** The price as Play shows it (for example "$4.99"), or empty until Play has answered. */
    var price: String = ""
        private set

    /** What to tell the person when something did not work (shown by the caller). */
    var message: String = ""
        private set

    private var details: ProductDetails? = null
    private var ready = false

    private val client: BillingClient = BillingClient.newBuilder(activity)
        .setListener { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                handle(purchases)
            } else if (result.responseCode != BillingClient.BillingResponseCode.USER_CANCELED) {
                say("The purchase did not go through (" + result.debugMessage.ifBlank { "code " + result.responseCode } + ").")
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Connects to Google Play (only in the Google Play build), then looks up the price and any earlier purchase. */
    fun start() {
        if (!BuildConfig.STORE) return
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                ready = result.responseCode == BillingClient.BillingResponseCode.OK
                if (ready) {
                    loadProduct()
                    restore()
                }
            }

            override fun onBillingServiceDisconnected() {
                ready = false
            }
        })
    }

    private fun loadProduct() {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()) { _, found ->
            val d = found.productDetailsList.firstOrNull()
            details = d
            activity.runOnUiThread {
                price = d?.oneTimePurchaseOfferDetails?.formattedPrice ?: ""
                onChange()
            }
        }
    }

    /** Looks for an earlier purchase on this Google account (after a reinstall, or on another phone). */
    fun restore() {
        if (!BuildConfig.STORE || !ready) return
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(purchases)
        }
    }

    /** Opens Google Play's purchase sheet. */
    fun buy() {
        val d = details
        if (!ready || d == null) {
            say("Google Play is not ready yet. Try again in a moment.")
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).build()))
            .build()
        client.launchBillingFlow(activity, params)
    }

    private fun handle(purchases: List<Purchase>) {
        for (p in purchases) {
            if (!p.products.contains(PRODUCT_ID)) continue
            if (p.purchaseState == Purchase.PurchaseState.PURCHASED) {
                if (!p.isAcknowledged) {
                    client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { }
                }
                activity.runOnUiThread {
                    unlocked = true
                    prefs.edit().putBoolean("unlocked", true).apply()
                    message = ""
                    onChange()
                }
            } else if (p.purchaseState == Purchase.PurchaseState.PENDING) {
                say("The purchase is waiting for approval.")
            }
        }
    }

    private fun say(text: String) {
        activity.runOnUiThread {
            message = text
            onChange()
        }
    }

    fun close() {
        if (client.isReady) client.endConnection()
    }
}
