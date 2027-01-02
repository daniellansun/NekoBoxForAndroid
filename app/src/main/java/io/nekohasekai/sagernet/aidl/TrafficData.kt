package io.nekohasekai.sagernet.aidl

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class TrafficData(
    val id: Long = 0L,
    val tx: Long = 0L,
    val rx: Long = 0L,
) : Parcelable
