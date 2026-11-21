package com.gardavo.qr

/**
 * Pairing codes for which every mask leaves a finder decoy, each with the mask an earlier encoder chose: the
 * one with the fewest decoys that a search along rows finds, then the lowest penalty. ZXing could not find
 * any of those symbols in an image, the third only when the image was turned a quarter.
 *
 * The first two are synthetic codes with valid P-256 keys. The third came from a seeded random sweep and has
 * a decoy that only a scan along the symbol's columns finds.
 */
internal val CODES_WITH_A_DECOY_UNDER_EVERY_MASK: Map<String, Int> =
    mapOf(
        "GARDAVO:1:G:192.168.221.56:8947:028766AEAA36F33382789DA53701FEE3932E41F77BE81B33BFF87AFCC75B126754:" +
            "A6D227BBF0AD5ABF7871B6FF9D8C42BF" to 3,
        "GARDAVO:1:G:192.168.221.56:8947:02D766AEAA36F33382789DA53701FEE3932E41F77BE81A33BFF87AFCC75B126754:" +
            "A6D227BBF0AD5ABF7871B6FF9D8C42BF" to 1,
        "GARDAVO:1:W:192.168.222.158:32134:02BBE81613E42E718259783100076D54C9D1DFE970334A8654E11323809F1DF4AE:" +
            "D02B1F60E2ABD58C4B8A879A80B0137B" to 0,
    )
