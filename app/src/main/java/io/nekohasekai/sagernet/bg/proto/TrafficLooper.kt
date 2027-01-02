package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.fmt.TAG_BYPASS
import io.nekohasekai.sagernet.fmt.TAG_PROXY
import io.nekohasekai.sagernet.ktx.Logs
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex

class TrafficLooper
    (
    val data: BaseService.Data, private val sc: CoroutineScope
) {

    companion object {
        private const val TRAFFIC_BATCH_SIZE = 500

        /**
         * Skip binder/notification speed posts when rates and session totals are
         * unchanged. Keeps the first post (previous == null).
         */
        internal fun shouldPostSpeed(previous: SpeedDisplayData?, next: SpeedDisplayData): Boolean {
            return previous != next
        }

        /**
         * After screen-off or leaving the foreground, the UI/notification may hold
         * a last-rendered snapshot while [lastPostedSpeed] already matches the
         * current rates. Force one post when either listener becomes active again.
         */
        internal fun shouldForceSpeedRefresh(
            wasListeningPostSpeed: Boolean,
            listenPostSpeed: Boolean,
            wasPostToForeground: Boolean,
            postToForeground: Boolean,
        ): Boolean {
            return (listenPostSpeed && !wasListeningPostSpeed) ||
                (postToForeground && !wasPostToForeground)
        }
    }

    private var job: Job? = null
    private val idMap = mutableMapOf<Long, TrafficUpdater.TrafficLooperData>() // id to 1 data
    private val tagMap = mutableMapOf<String, TrafficUpdater.TrafficLooperData>() // tag to 1 data
    private val stateMutex = Mutex()
    private var trafficUpdater: TrafficUpdater? = null
    private var lastPostedSpeed: SpeedDisplayData? = null
    private var wasListeningPostSpeed = false
    private var wasPostToForeground = false

    private data class LoopSnapshot(
        val speed: SpeedDisplayData,
        val trafficUpdates: ArrayList<TrafficData>,
        val postToForeground: Boolean,
    )

    private suspend fun <T> withStateLock(block: suspend () -> T): T {
        stateMutex.lock()
        return try {
            block()
        } finally {
            stateMutex.unlock()
        }
    }

    suspend fun stop() {
        job?.cancelAndJoin()
        job = null
        // finally traffic post
        if (!DataStore.profileTrafficStatistics) return
        val batches = withStateLock {
            val traffic = mutableMapOf<Long, TrafficData>()
            data.proxy?.config?.trafficMap?.forEach { (_, ents) ->
                for (ent in ents) {
                    // One unknown id used to abort the rest of the final post.
                    val item = idMap[ent.id] ?: continue
                    ent.rx = item.rx
                    ent.tx = item.tx
                    ProfileManager.updateTraffic(ent.id, ent.rx, ent.tx)
                    traffic[ent.id] = TrafficData(
                        id = ent.id,
                        rx = ent.rx,
                        tx = ent.tx,
                    )
                }
            }
            if (traffic.isEmpty()) {
                emptyList()
            } else {
                traffic.values.chunked(TRAFFIC_BATCH_SIZE).map {
                    TrafficDataBatch(ArrayList(it))
                }
            }
        }
        if (batches.isNotEmpty()) {
            data.binder.broadcast { callback ->
                batches.forEach { callback.cbTrafficUpdate(it) }
            }
        }
        Logs.d("finally traffic post done")
    }

    internal var delayFn: suspend (Long) -> Unit = { delay(it) }
    internal var nowMillis: () -> Long = { System.currentTimeMillis() }

    fun start() {
        if (job?.isActive == true) return
        job = sc.launch { loop() }
    }

    private var selectorNowId = -114514L
    private var selectorNowFakeTag = ""

    suspend fun selectMain(id: Long) = withStateLock {
        selectMainLocked(id)
    }

    private suspend fun selectMainLocked(id: Long) {
        Logs.d("select traffic count $TAG_PROXY to $id, old id is $selectorNowId")
        val oldData = idMap[selectorNowId]
        val newData = idMap[id] ?: return
        val trafficMap = data.proxy?.config?.trafficMap
        oldData?.let {
            val oldTag = selectorNowFakeTag
            it.tag = oldTag
            it.ignore = true
            val ents = trafficMap?.get(oldTag)
            if (ents != null) {
                for (ent in ents) {
                    val item = idMap[ent.id] ?: continue
                    item.tag = oldTag
                    item.ignore = true
                    if (DataStore.profileTrafficStatistics) {
                        ent.rx = item.rx
                        ent.tx = item.tx
                        ProfileManager.updateTraffic(ent.id, ent.rx, ent.tx)
                    }
                }
            }
        }
        val newTag = newData.tag
        selectorNowFakeTag = newTag
        selectorNowId = id
        newData.tag = TAG_PROXY
        newData.ignore = false
        trafficMap?.get(newTag)?.forEach { ent ->
            idMap[ent.id]?.let { item ->
                item.tag = TAG_PROXY
                item.ignore = false
            }
        }
    }

    suspend fun resetTraffic(profileIds: LongArray) {
        val targetIds = profileIds.asSequence().filter { it > 0L }.toHashSet()
        if (targetIds.isEmpty()) return

        val batches = withStateLock {
            trafficUpdater?.updateAll()
            val changed = linkedMapOf<Long, TrafficData>()
            idMap.forEach { (id, item) ->
                if (id > 0L && id !in targetIds && item.hasTrafficDelta) {
                    changed[id] = TrafficData(id = id, rx = item.rx, tx = item.tx)
                }
            }

            data.proxy?.config?.trafficMap?.values?.forEach { entities ->
                entities.forEach { entity ->
                    if (entity.id in targetIds) {
                        entity.tx = 0L
                        entity.rx = 0L
                    }
                }
            }
            targetIds.forEach { id ->
                idMap[id]?.apply {
                    tx = 0L
                    rx = 0L
                    txBase = 0L
                    rxBase = 0L
                    txRate = 0L
                    rxRate = 0L
                    hasTrafficDelta = false
                }
                changed[id] = TrafficData(id = id, rx = 0L, tx = 0L)
            }
            ProfileManager.resetTraffic(targetIds.toLongArray())
            changed.values.chunked(TRAFFIC_BATCH_SIZE).map {
                TrafficDataBatch(ArrayList(it))
            }
        }
        data.binder.broadcast { callback ->
            if (data.binder.callbackIdMap[callback] ==
                SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND
            ) {
                batches.forEach { callback.cbTrafficUpdate(it) }
            }
        }
    }

    private suspend fun loop() {
        val delayMs = DataStore.speedInterval.toLong()
        val showDirectSpeed = DataStore.showDirectSpeed
        val profileTrafficStatistics = DataStore.profileTrafficStatistics
        if (delayMs == 0L) return

        // for display
        val itemBypass = TrafficUpdater.TrafficLooperData(tag = TAG_BYPASS)

        while (currentCoroutineContext().isActive) {
            val proxy = data.proxy
            if (proxy == null) {
                delayFn(delayMs)
                continue
            }
            if (!proxy.isInitialized()) {
                // Spinning here pegs a core until init finishes or the job is cancelled.
                delayFn(delayMs)
                continue
            }

            // Hold the state lock only for map/stats work. Binder IPC used to run
            // inside the lock and stalled selectMain / resetTraffic / stop.
            val snapshot = withStateLock {
                if (trafficUpdater == null) {
                    idMap.clear()
                    tagMap.clear()
                    idMap[-1] = itemBypass
                    //
                    val tags = hashSetOf(TAG_PROXY, TAG_BYPASS)
                    proxy.config.trafficMap.forEach { (tag, ents) ->
                        tags.add(tag)
                        for (ent in ents) {
                            val item = TrafficUpdater.TrafficLooperData(
                                tag = tag,
                                rx = ent.rx,
                                tx = ent.tx,
                                rxBase = ent.rx,
                                txBase = ent.tx,
                                ignore = proxy.config.selectorGroupId >= 0L,
                            )
                            idMap[ent.id] = item
                            tagMap[tag] = item
                            Logs.d("traffic count $tag to ${ent.id}")
                        }
                    }
                    if (proxy.config.selectorGroupId >= 0L) {
                        selectMainLocked(proxy.config.mainEntId)
                    }
                    //
                    trafficUpdater = TrafficUpdater(
                        box = proxy.box,
                        items = idMap.values.toList(),
                        nowMillis = nowMillis,
                    )
                    proxy.box.setV2rayStats(tags.joinToString("\n"))
                }

                trafficUpdater!!.updateAll()
                currentCoroutineContext().ensureActive()

                // add all non-bypass to "main"
                var mainTxRate = 0L
                var mainRxRate = 0L
                var mainTx = 0L
                var mainRx = 0L
                tagMap.forEach { (_, it) ->
                    if (!it.ignore) {
                        mainTxRate += it.txRate
                        mainRxRate += it.rxRate
                    }
                    mainTx += it.tx - it.txBase
                    mainRx += it.rx - it.rxBase
                }

                val trafficUpdates = arrayListOf<TrafficData>()
                if (profileTrafficStatistics) {
                    idMap.forEach { (id, item) ->
                        if (id > 0L && item.hasTrafficDelta) {
                            trafficUpdates.add(TrafficData(id = id, rx = item.rx, tx = item.tx))
                        }
                    }
                }
                LoopSnapshot(
                    speed = SpeedDisplayData(
                        mainTxRate,
                        mainRxRate,
                        if (showDirectSpeed) itemBypass.txRate else 0L,
                        if (showDirectSpeed) itemBypass.rxRate else 0L,
                        mainTx,
                        mainRx
                    ),
                    trafficUpdates = trafficUpdates,
                    postToForeground = data.state == BaseService.State.Connected
                        && data.binder.callbackIdMap.containsValue(
                            SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND
                        ),
                )
            }
            currentCoroutineContext().ensureActive()

            val listenNow = data.notification?.listenPostSpeed == true
            val forceRefresh = shouldForceSpeedRefresh(
                wasListeningPostSpeed,
                listenNow,
                wasPostToForeground,
                snapshot.postToForeground,
            )
            wasListeningPostSpeed = listenNow
            wasPostToForeground = snapshot.postToForeground
            val speedChanged = forceRefresh || shouldPostSpeed(lastPostedSpeed, snapshot.speed)
            var deliveredSpeed = false
            if (snapshot.postToForeground && (speedChanged || snapshot.trafficUpdates.isNotEmpty())) {
                data.binder.broadcast { callback ->
                    if (data.binder.callbackIdMap[callback] ==
                        SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND
                    ) {
                        if (speedChanged) {
                            callback.cbSpeedUpdate(snapshot.speed)
                            deliveredSpeed = true
                        }
                        if (snapshot.trafficUpdates.isNotEmpty()) {
                            snapshot.trafficUpdates.chunked(TRAFFIC_BATCH_SIZE).forEach {
                                callback.cbTrafficUpdate(TrafficDataBatch(ArrayList(it)))
                            }
                        }
                    }
                }
            }

            // ServiceNotification
            data.notification?.apply {
                if (listenPostSpeed && speedChanged) {
                    postNotificationSpeedUpdate(snapshot.speed)
                    deliveredSpeed = true
                }
            }
            // Only advance the dedupe cursor when a consumer actually got the
            // snapshot, so a screen-off / background period still refreshes on
            // reattach even if rates moved while nobody was listening.
            if (deliveredSpeed) {
                lastPostedSpeed = snapshot.speed
            }

            delayFn(delayMs)
        }
    }
}
