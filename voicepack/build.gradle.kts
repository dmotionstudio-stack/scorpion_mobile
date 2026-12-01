plugins {
    id("com.android.asset-pack")
}

// The natural voice for the Google Play build: delivered with the app at install time, and read like any other file of the app's assets.
assetPack {
    packName.set("voicepack")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}
