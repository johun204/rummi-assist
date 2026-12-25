package com.johun.rummiassist

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.Switch
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 설정 안내 화면. 실제 동작은 접근성 서비스(AssistService)가 한다. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var autoSwitch: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 루미큐브 실행 알림을 띄우려면 알림 권한이 필요(Android 13+)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        // 디버그 빌드 전용: 감지할 게임 패키지 바꾸기(에뮬레이터 시험용)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            intent.getStringExtra("gamePackage")?.let { AssistService.prefs(this).edit().putString(AssistService.KEY_GAME_PKG, it).apply() }
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        col.addView(TextView(this).apply { text = "루미 도우미"; textSize = 26f; gravity = Gravity.START })
        // 버전 + GitHub 릴리스 업데이트
        val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        val versionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val versionText = TextView(this).apply { textSize = 14f; text = "현재 버전 v$current · 최신 버전 확인 중…" }
        val updateBtn = Button(this).apply { text = "업데이트"; visibility = android.view.View.GONE }
        versionRow.addView(versionText, LinearLayout.LayoutParams(0, -2, 1f))
        versionRow.addView(updateBtn)
        col.addView(versionRow)
        Updater.latest { rel ->
            when {
                rel == null -> versionText.text = "현재 버전 v$current · 최신 버전을 확인하지 못했어요"
                Updater.compare(rel.version, current) > 0 -> {
                    versionText.text = "현재 버전 v$current · 새 버전 v${rel.version} 이 있어요"
                    updateBtn.visibility = android.view.View.VISIBLE
                    updateBtn.setOnClickListener { Updater.install(this, rel) { msg -> versionText.text = msg } }
                }
                else -> versionText.text = "현재 버전 v$current · 최신 버전이에요"
            }
        }
        status = TextView(this).apply { textSize = 16f; setPadding(0, pad / 2, 0, pad / 2) }
        col.addView(status)
        val prefs = AssistService.prefs(this)
        col.addView(Switch(this).apply {
            text = "루미큐브 분석"
            textSize = 20f
            isChecked = prefs.getBoolean(AssistService.KEY_ENABLED, true)
            setPadding(0, pad / 2, 0, pad / 2)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(AssistService.KEY_ENABLED, on).apply(); refresh() }
        })
        col.addView(Switch(this).apply {
            text = "자동으로 내기"
            textSize = 20f
            isChecked = prefs.getBoolean(AssistService.KEY_AUTO, false)
            setPadding(0, 0, 0, pad / 2)
            setOnCheckedChangeListener { _, on -> if (on) AssistService.warnAuto(this@MainActivity); prefs.edit().putBoolean(AssistService.KEY_AUTO, on).apply() }
            autoSwitch = this
        })
        // 남은 시간 숫자가 보이기 전(약 16초 전)까지만 쓰는 값
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply { text = "턴 제한 시간(초)"; textSize = 16f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(android.widget.EditText(this@MainActivity).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(prefs.getInt(AssistService.KEY_TURN_SECONDS, AssistService.TURN_SECONDS).toString())
                width = (80 * d).toInt()
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(e: android.text.Editable?) {
                        e?.toString()?.toIntOrNull()?.takeIf { it in 20..600 }?.let { prefs.edit().putInt(AssistService.KEY_TURN_SECONDS, it).apply() }
                    }
                })
            })
        })
        col.addView(Button(this).apply {
            text = "1. 접근성 서비스 켜기"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        col.addView(Button(this).apply {
            text = "(켜기가 막혀 있으면) 앱 정보 → ⋮ → 제한된 설정 허용"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        col.addView(TextView(this).apply {
            textSize = 15f
            setPadding(0, pad, 0, 0)
            text = """
                사용법
                • 루미큐브를 실행하면 「어시스턴트를 켤까요?」 알림이 뜹니다. 「켜기」를 누르면 게임 위에 한 줄 창이 나타납니다.
                  게임을 나가면 꺼지고, 10분 안에 돌아오면 묻지 않고 다시 켜집니다.
                • 내 차례가 되면 노란 화살표대로 옮기세요. 흐린 화살표는 그다음 할 것입니다.
                  타일 묶음을 굵은 테두리로 감싼 것은 꾹 눌러 한 번에 끄는 이동입니다.
                • 창에 「여기서 멈춰도 됨」이 보일 때 ✓를 누르면 판이 유효하게 끝납니다.
                  남은 시간 안에 끝낼 수 있는 것만 안내하고, 낼 것이 없으면 「뽑으세요」라고 알려 줍니다.
                • 손패 조커는 이번 턴에 손패를 모두 털 수 있을 때만 씁니다.
                • 첫 등록(30점) 전이면 창의 「등록 후」를 눌러 「등록 전」으로 바꾸세요. 등록하고 나면 자동으로 돌아옵니다.
                • 「LIVE」를 누르면 분석을 멈추고, 창은 끌어서 옮길 수 있습니다.
                • 「자동으로 내기」를 켜면 내 차례에 앱이 타일을 한 장씩 옮기고, 더 낼 것이 없으면 ✓를 눌러 턴을 끝내거나 +를 눌러 뽑습니다.
                  화면을 만지면 그 턴은 바로 멈추고 화살표 안내로 돌아갑니다. 온라인 대전에서는 계정 제재 위험이 있을 수 있습니다.
                • 「루미큐브 분석」을 끄면 아무 일도 하지 않아 배터리를 쓰지 않습니다.
                • 화면은 기기 안에서만 분석하며 어디에도 전송하지 않습니다.
            """.trimIndent()
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        autoSwitch.isChecked = AssistService.prefs(this).getBoolean(AssistService.KEY_AUTO, false) // 게임 위 창에서 바꿨을 수 있음
        refresh()
    }

    private fun refresh() {
        val enabled = AssistService.prefs(this).getBoolean(AssistService.KEY_ENABLED, true)
        status.text = when {
            !isServiceEnabled() -> "❌ 접근성 서비스 꺼짐 — 아래 1번 버튼으로 켜 주세요"
            !enabled -> "⏸ 분석 꺼짐 — 아무 작업도 하지 않습니다"
            else -> "✅ 켜짐 — 루미큐브를 실행하면 알림으로 물어봅니다"
        }
    }

    private fun isServiceEnabled(): Boolean {
        val me = ComponentName(this, AssistService::class.java).flattenToString()
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { it.equals(me, ignoreCase = true) }
    }
}
