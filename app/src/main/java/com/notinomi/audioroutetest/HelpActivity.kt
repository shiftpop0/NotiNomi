package com.notinomi.audioroutetest

import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.notinomi.audioroutetest.databinding.ActivityHelpBinding

class HelpActivity : AppCompatActivity() {
    private data class HelpSection(val title: String, val body: String)

    private lateinit var binding: ActivityHelpBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()
        binding.backButton.setOnClickListener { finish() }
        binding.searchInput.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) =
                    Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    render(s?.toString().orEmpty())
                }

                override fun afterTextChanged(s: Editable?) = Unit
            },
        )
        render("")
    }

    private fun render(query: String) {
        val keyword = query.trim()
        val visible = HELP_SECTIONS.filter {
            keyword.isBlank() ||
                it.title.contains(keyword, ignoreCase = true) ||
                it.body.contains(keyword, ignoreCase = true)
        }
        binding.helpContainer.removeAllViews()
        visible.forEach { section -> binding.helpContainer.addView(sectionView(section)) }
        binding.emptyText.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun sectionView(section: HelpSection): View = LinearLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(10) }
        background = ContextCompat.getDrawable(context, R.drawable.bg_card)
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        addView(
            TextView(context).apply {
                text = section.title
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            },
        )
        addView(
            TextView(context).apply {
                text = section.body
                textSize = 14f
                setLineSpacing(0f, 1.18f)
                setPadding(0, dp(8), 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            },
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        val HELP_SECTIONS = listOf(
            HelpSection(
                "快速开始",
                """
                1. 在系统设置中允许 NotiNomi 读取通知。
                2. 在“允许播报的 App”中选择微信或其他消息 App。
                3. 连接车机蓝牙电话通道并选择目标设备。
                4. 调整消息累计参数，打开实时播报总开关。
                5. 先播放示例消息，再发送真实测试消息。

                测试车机功能时请保持安全停车。总开关关闭后，新通知不会进入播报链路。
                """.trimIndent(),
            ),
            HelpSection(
                "允许播报的 App",
                """
                NotiNomi 只处理用户明确加入允许列表的 App。没有选择任何 App 时不会读取或播报第三方消息。

                全选可能包含验证码、银行和隐私通知，建议只选择确实需要驾驶时收听的消息 App。移除某个 App 后，其尚未播报的消息会被跳过。
                """.trimIndent(),
            ),
            HelpSection(
                "车机播报与音量",
                """
                车机播报使用蓝牙通信音频通道。播报期间车机音乐会暂停，整批消息结束后恢复。音量通常由车机通话音量控制，不等同于媒体音量。

                如果检测到真实电话或微信语音等已有通信会话，NotiNomi 不会争抢音频路由。多个蓝牙通信设备同时存在时必须手动选择目标。
                """.trimIndent(),
            ),
            HelpSection(
                "连续消息等待时间",
                """
                这是从“最近一条同组消息”开始计算的静默时间。期间又收到同一会话消息时会重新计时。

                调小：播报更及时，但更容易频繁暂停音乐。
                调大：更容易合并连续消息，但首条消息等待更久。
                推荐值为 2 秒；设置为 0 秒表示即时封闭批次。
                """.trimIndent(),
            ),
            HelpSection(
                "单批最长等待时间",
                """
                这是从本批第一条消息开始计算的总等待上限，不会被新消息重置。它用于防止活跃群聊一直有新消息而永远不开始播报。

                实际开始准备播报的时间取“连续消息安静到期”和“最长等待到期”中较早者。最长等待不能小于连续消息等待，推荐值为 5 秒。
                """.trimIndent(),
            ),
            HelpSection(
                "消息分组、顺序与合并",
                """
                同一个 App、同一个会话属于同组。一个已经封闭的批次会完整播报，不会在中间插入其他联系人消息。

                当前会话可以优先连续播放下一批；为避免高频群聊阻塞所有人，连续两批后会让等待最久的其他会话先播。播报过程中到达的新消息进入下一批。
                """.trimIndent(),
            ),
            HelpSection(
                "微信消息说明",
                """
                NotiNomi 会识别微信通知中的单聊、群聊发送者和“[N条]”累计前缀。累计数字只用于判断新增消息，不会和联系人名称重复播报。

                纯数字正文会明确读成“消息内容是数字……”，多位数字按位播报。能够读取多少内容取决于微信和系统通知隐私设置。
                """.trimIndent(),
            ),
            HelpSection(
                "锁屏隐私",
                """
                默认在手机锁屏时暂停播报。启用该选项后，锁屏期间只记录消息被策略跳过，不保存或导出正文。

                如果关闭锁屏暂停，附近乘客可能听到私人消息。手机外放调试时尤其需要注意。
                """.trimIndent(),
            ),
            HelpSection(
                "AI 摘要与数据去向",
                """
                AI 摘要默认关闭。开启后，两条及以上的累计消息或超过阈值的长消息会发送给用户配置的 DeepSeek 服务进行压缩。

                没有网络、密钥无效、超时或服务失败时会立即使用本地合并，不会卡住队列。API 密钥只保存在本机安全存储中，不写入日志；通知正文也不会进入导出日志。
                """.trimIndent(),
            ),
            HelpSection(
                "日志与故障排查",
                """
                日志页支持滑动、复制、清空和导出。导出内容包含通知来源、批次数量、等待原因、路由和错误类型，不包含消息正文或 API 密钥。

                没有声音时依次检查：通知读取是否已连接、App 是否在允许列表、总开关、蓝牙通信端点、TTS 状态以及是否存在真实电话。之后导出日志用于分析。
                """.trimIndent(),
            ),
        )
    }
}
