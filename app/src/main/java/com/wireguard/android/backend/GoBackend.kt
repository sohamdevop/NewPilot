package com.wireguard.android.backend

object GoBackend {
    init {
        System.loadLibrary("wg-go")
    }

    @JvmStatic
    external fun wgTurnOn(ifname: String, tunFd: Int, settings: String): Int

    @JvmStatic
    external fun wgTurnOff(handle: Int)

    @JvmStatic
    external fun wgGetSocketV4(handle: Int): Int

    @JvmStatic
    external fun wgGetSocketV6(handle: Int): Int

    @JvmStatic
    external fun wgGetConfig(handle: Int): String?

    @JvmStatic
    external fun wgVersion(): String?
}
