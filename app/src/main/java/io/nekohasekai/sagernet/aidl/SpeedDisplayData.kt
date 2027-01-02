package io.nekohasekai.sagernet.aidl

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class SpeedDisplayData(
    // Bytes per second
    val txRateProxy: Long = 0L,
    val rxRateProxy: Long = 0L,
    val txRateDirect: Long = 0L,
    val rxRateDirect: Long = 0L,

    // Bytes for the current session
    // Outbound "bypass" usage is not counted
    val txTotal: Long = 0L,
    val rxTotal: Long = 0L,
) : Parcelable
