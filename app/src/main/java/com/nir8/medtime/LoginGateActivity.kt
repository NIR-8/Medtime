package com.nir8.medtime

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Branded first-run entry screen. A remembered guest choice bypasses the gate
 * on later launches; users can connect OneVault later from Settings.
 */
class LoginGateActivity : Activity() {
    private val ink = 0xFF183B32.toInt()
    private val green = 0xFF26745A.toInt()
    private val paper = 0xFFF5F7F3.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val muted = 0xFF718078.toInt()
    private val mint = 0xFFE5F2EA.toInt()
    private val line = 0xFFE4EAE5.toInt()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun panel(color: Int, radius: Float = 16f, stroke: Int? = null) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius.toInt()).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = paper
        window.navigationBarColor = paper
        // Connected users and users who chose guest mode go straight to MedTime.
        val onboarding = getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE)
        if (VaultSync.hasAccount(this) || onboarding.getBoolean("skipped", false)) {
            enterDashboard()
            return
        }
        renderGate()
    }

    private fun renderGate() {
        val status = VaultSync.connectionStatus(this)
        val connected = VaultSync.hasAccount(this)
        val prefs = getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(paper)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }

        page.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_medtime)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(88), dp(88)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(18)
        })

        page.addView(TextView(this).apply {
            text = "WELCOME TO MEDTIME"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ink)
        })
        page.addView(TextView(this).apply {
            text = "Right Medicine. Right Time. Every Time."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(22))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = panel(white, 18f, line)
        }

        if (connected) {
            card.addView(TextView(this).apply {
                text = if(status=="error") "Your OneVault account is connected" else "Your OneVault is connected"
                textSize = 19f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
            })
            card.addView(TextView(this).apply {
                text = if(status=="error") "Your sign-in is valid. Cloud sync needs attention, but your local medicine schedule is available." else "Your account is ready. Continue to your medicine schedule."
                textSize = 13f
                setTextColor(muted)
                setPadding(0, dp(8), 0, dp(16))
            })
            page.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            page.addView(Button(this).apply {
                text = "Continue to MedTime"
                isAllCaps = false
                textSize = 16f
                setTextColor(white)
                background = panel(green, 14f)
                setOnClickListener { enterDashboard() }
            }, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(10) })
            page.addView(Button(this).apply {
                text = "Switch OneVault account"
                isAllCaps = false
                setTextColor(green)
                background = panel(mint, 14f)
                setOnClickListener {
                    VaultSync.signOut(this@LoginGateActivity)
                    renderGate()
                }
            }, LinearLayout.LayoutParams(-1, dp(50)))
        } else {
            card.addView(TextView(this).apply {
                text = "Sign in to continue to MedTime"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
            })
            card.addView(TextView(this).apply {
                text = "Use your OneVault ID to securely access MedTime and sync supported medicine and schedule data across NIR8 apps."
                textSize = 13f
                setTextColor(muted)
                setPadding(0, dp(7), 0, dp(14))
            })
            val user = EditText(this).apply {
                hint = "OneVault ID"
                setSingleLine(true)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(14), 0, dp(14), 0)
                background = panel(paper, 12f, line)
            }
            val password = EditText(this).apply {
                hint = "OneVault password"
                setSingleLine(true)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(dp(14), 0, dp(14), 0)
                background = panel(paper, 12f, line)
            }
            card.addView(user, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(10) })
            card.addView(password, LinearLayout.LayoutParams(-1, dp(52)))
            page.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

            page.addView(Button(this).apply {
                text = "Sign in & sync securely"
                isAllCaps = false
                textSize = 15f
                setTextColor(white)
                background = panel(green, 14f)
                setOnClickListener {
                    val id = user.text.toString().trim()
                    val secret = password.text.toString()
                    if (id.isBlank() || secret.isBlank()) {
                        Toast.makeText(this@LoginGateActivity, "Enter your OneVault ID and password.", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    isEnabled = false
                    text = "Connecting…"
                    VaultSync.connectAndSync(this@LoginGateActivity, id, secret) { ok, message ->
                        runOnUiThread {
                            Toast.makeText(this@LoginGateActivity, message, Toast.LENGTH_LONG).show()
                            if (ok) {
                                prefs.edit().putBoolean("skipped", false).putInt("onboarding_version", 2).apply()
                                enterDashboard()
                            } else {
                                isEnabled = true
                                text = "Sign in & sync securely"
                            }
                        }
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(9) })

            page.addView(Button(this).apply {
                text = "Create a new Vault ID"
                isAllCaps = false
                setTextColor(green)
                background = panel(mint, 14f)
                setOnClickListener { showRegistration() }
            }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(8) })

            page.addView(Button(this).apply {
                text = "Skip for now"
                isAllCaps = false
                textSize = 15f
                setTextColor(green)
                background = panel(white, 14f, line)
                setOnClickListener {
                    prefs.edit().putBoolean("skipped", true).putInt("onboarding_version", 2).apply()
                    enterDashboard()
                }
            }, LinearLayout.LayoutParams(-1, dp(50)))
        }

        page.addView(TextView(this).apply {
            text = "You can use MedTime on this device without connecting OneVault. Connect later from Settings to enable sync."
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(dp(8), dp(18), dp(8), 0)
        })

        setContentView(scroll)
    }

    private fun enterDashboard() {
        startActivity(android.content.Intent(this, MainActivity::class.java).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        finish()
    }

    private fun showRegistration() {
        val dialog = Dialog(this)
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(paper)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(12), dp(8))
            setBackgroundColor(ink)
        }
        header.addView(TextView(this).apply {
            text = "ONEVAULT REGISTRATION"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(white)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(Button(this).apply {
            text = "Close"
            isAllCaps = false
            setOnClickListener { dialog.dismiss() }
        })
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            webViewClient = WebViewClient()
            webChromeClient = android.webkit.WebChromeClient()
            loadUrl("https://nir-8.github.io/OneVault/?create=1")
        }
        shell.addView(header)
        shell.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(shell)
        dialog.setOnDismissListener { web.destroy() }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
    }
}
