package io.nekohasekai.sagernet.ui

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.LayoutStunBinding
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import libcore.Libcore

class StunActivity : ThemedActivity() {

    private lateinit var binding: LayoutStunBinding

    companion object {
        @Volatile
        internal var stunTester: (String) -> libcore.StunResult? = { Libcore.stunTest(it) }
    }

    internal var testJob: kotlinx.coroutines.Job? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutStunBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar!!.apply {
            setTitle(R.string.stun_test)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.baseline_arrow_back_24)
        }
        binding.stunTest.setOnClickListener {
            doTest()
        }
    }

    fun doTest() {
        val server = binding.natStunServer.text.toString()
        binding.waitLayout.isVisible = true
        testJob = runOnDefaultDispatcher {
            val result = try {
                val stunResult = stunTester(server)
                    ?: throw Exception("STUN test returned null")
                if (stunResult.success) {
                    stunResult.text
                } else {
                    throw Exception(stunResult.text.takeIf { !it.isNullOrBlank() } ?: "STUN test failed")
                }
            } catch (e: Exception) {
                onMainDispatcher {
                    binding.waitLayout.isVisible = false
                    if (!isFinishing && !isDestroyed) {
                        AlertDialog.Builder(this@StunActivity)
                            .setTitle(R.string.error_title)
                            .setMessage(e.readableMessage)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                finish()
                            }
                            .setOnCancelListener {
                                finish()
                            }
                            .show()
                    }
                }
                return@runOnDefaultDispatcher
            }
            onMainDispatcher {
                binding.waitLayout.isVisible = false
                binding.natResult.text = result
            }
        }
    }

}