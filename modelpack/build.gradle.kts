plugins {
    id("com.android.asset-pack")
}

// The model that comes with the Google Play build (Qwen3 1.7B, 1.1 GB): Google Play downloads it right after the app is installed.
assetPack {
    packName.set("modelpack")
    dynamicDelivery {
        deliveryType.set("fast-follow")
    }
}
