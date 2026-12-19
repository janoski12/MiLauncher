package cl.alejandro.milauncher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Logo de la marca a pantalla completa al encender la radio, con "LANCER GLX" debajo.
 *
 * Con el permiso "Mostrar sobre otras apps" se dibuja en una ventana encima de cualquier app (la radio
 * suele abrir al encender la última app usada: el logo aparece encima y al irse queda esa app).
 * Sin el permiso se dibuja encima de la pantalla principal y solo se ve si el launcher está al frente.
 * los diamantes llegan uno por uno, luego el texto, se queda unos segundos y desaparece.
 * Tocar la pantalla lo salta.
 *
 * Los diamantes se dibujan en DiamondsView (abajo) y "MITSUBISHI" es res/drawable-nodpi/logo_texto.png.
 * Para cambiar la duración, edita TOTAL_MS (se cuenta desde que el logo se ve en pantalla).
 * Para desactivarlo, pon ENABLED = false.
 */
class Splash(private val activity: Activity) {

    private var view: View? = null
    private var detach: (() -> Unit)? = null   // quita el logo de la pantalla

    /** Se llama cuando el logo empieza a desaparecer (para el barrido del velocímetro). */
    var onHide: (() -> Unit)? = null

    val isShowing get() = view != null

    /** false mientras Android todavía no muestra la ventana del launcher (recién arrancada). */
    private var windowShown = true
    private var pendingStart: (() -> Unit)? = null

    /**
     * Muestra el logo. [waitForWindow] = true al crear la pantalla (arranque): la animación espera
     * a que Android termine de mostrar el launcher, que en la radio recién encendida puede tardar.
     */
    fun show(waitForWindow: Boolean = false) {
        if (!ENABLED || view != null) return

        val dp = activity.resources.displayMetrics.density
        val screenH = activity.resources.displayMetrics.heightPixels

        // Los tres diamantes (dibujados, para animarlos por separado) y "MITSUBISHI" debajo
        val diamonds = DiamondsView(activity)
        val diamondsH = (screenH * 0.36f).toInt()
        val diamondsW = diamondsH * 641 / 555
        val brand = ImageView(activity).apply {
            setImageResource(R.drawable.logo_texto)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        // Debajo: el nombre del auto en plata, como la placa del maletero
        val name = TextView(activity).apply {
            setText(R.string.car_name)
            setTextColor(activity.getColor(R.color.silver))
            textSize = 30f
            letterSpacing = 0.45f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val line = View(activity).apply { setBackgroundResource(R.drawable.accent_line) }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(diamonds, LinearLayout.LayoutParams(diamondsW, diamondsH))
            // El texto mide 553 de los 641 de ancho del logo original
            addView(brand, LinearLayout.LayoutParams(diamondsW * 553 / 641, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (12 * dp).toInt()
            })
            addView(line, LinearLayout.LayoutParams((90 * dp).toInt(), (3 * dp).toInt()).apply {
                topMargin = (22 * dp).toInt()
            })
            addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (10 * dp).toInt()
            })
        }
        val overlay = FrameLayout(activity).apply {
            setBackgroundColor(0xFF000000.toInt())
            isClickable = true   // que los toques no lleguen a los botones de abajo
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { hide() }
        }
        val overApps = canDrawOverApps(activity) && addOverApps(overlay)
        if (!overApps) {
            val root = activity.window.decorView as ViewGroup
            root.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            detach = { root.removeView(overlay) }
        }
        view = overlay

        // La animación parte recién cuando el logo se ve en pantalla. Al arrancar la radio,
        // Android demora varios segundos en mostrar el launcher: si partiera antes, se vería
        // el logo ya armado y quieto.
        windowShown = !waitForWindow
        brand.alpha = 0f
        for (v in listOf(line, name)) v.alpha = 0f
        whenVisible(overlay, overApps) {
            // 1) Los diamantes llegan uno por uno: arriba, izquierda, derecha.
            diamonds.start()
            // 2) Aparece "MITSUBISHI".
            brand.animate().alpha(1f).setStartDelay(1000).setDuration(500)
                .setInterpolator(DecelerateInterpolator()).start()
            // 3) Suben la línea roja y "LANCER GLX".
            for (v in listOf(line, name)) {
                v.translationY = 12 * dp
                v.animate().alpha(1f).translationY(0f).setStartDelay(1300)
                    .setDuration(600).setInterpolator(DecelerateInterpolator()).start()
            }
            overlay.postDelayed({ if (view === overlay) hide() }, TOTAL_MS - FADE_OUT_MS)
        }
    }

    /** Pone el logo en una ventana encima de todas las apps. false si la radio no lo deja. */
    private fun addOverApps(overlay: View): Boolean {
        val wm = activity.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            // Sin foco: el teclado y los botones del volante siguen yendo a la app de abajo.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE
        )
        return try {
            wm.addView(overlay, params)
            detach = {
                try {
                    wm.removeView(overlay)
                } catch (e: Exception) {
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Ejecuta [start] cuando [v] ya se dibujó y la ventana ya está a la vista, con una pausa
     * corta para que la radio termine de mostrar la pantalla (recién encendida va lenta).
     * [overApps]: el logo está encima de todo; al arrancar solo hay que esperar a que termine
     * la animación de encendido de la radio.
     */
    private fun whenVisible(v: View, overApps: Boolean, start: () -> Unit) {
        val startDelay = if (windowShown) START_DELAY_MS else BOOT_DELAY_MS
        val go: () -> Unit = {
            pendingStart = null
            v.postDelayed({ if (view === v) start() }, startDelay)
        }
        v.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                v.viewTreeObserver.removeOnPreDrawListener(this)
                if (windowShown) {
                    go()
                } else if (overApps) {
                    afterBootAnimation(v, go)
                } else {
                    pendingStart = go
                    // Por si Android nunca avisa que la ventana apareció: parte igual.
                    v.postDelayed({ pendingStart?.invoke() }, MAX_WAIT_MS)
                }
                return true
            }
        })
    }

    /** Espera (sin trabar la pantalla) a que termine la animación de encendido de la radio. */
    private fun afterBootAnimation(v: View, done: () -> Unit) {
        Thread {
            val until = SystemClock.elapsedRealtime() + MAX_WAIT_MS
            while (SystemClock.elapsedRealtime() < until && bootAnimationRunning()) Thread.sleep(200)
            v.post(done)
        }.start()
    }

    /** La ventana del launcher terminó de aparecer (MainActivity lo avisa al recibir el foco). */
    fun onWindowShown() {
        windowShown = true
        pendingStart?.invoke()
    }

    /** Desaparece con un fundido y deja ver la pantalla principal. */
    fun hide() {
        val v = view ?: return
        view = null
        onHide?.invoke()
        onHide = null
        v.isClickable = false
        val remove = detach   // propio de este logo (puede mostrarse otro mientras este se va)
        detach = null
        v.animate().alpha(0f).setDuration(FADE_OUT_MS).setInterpolator(AccelerateInterpolator())
            .withEndAction { remove?.invoke() }
            .start()
    }

    /** Quita el logo de inmediato (por ejemplo, si la pantalla se apaga mientras se muestra). */
    fun cancel() {
        onHide = null
        pendingStart = null
        val v = view ?: return
        view = null
        v.animate().cancel()
        detach?.invoke()
        detach = null
    }

    companion object {
        const val ENABLED = true
        const val TOTAL_MS = 3000L
        private const val FADE_OUT_MS = 500L
        private const val MAX_WAIT_MS = 6000L     // lo más que se espera a que aparezca la ventana
        private const val BOOT_DELAY_MS = 1000L   // al arrancar, más pausa: la radio va lenta
        private const val START_DELAY_MS = 300L   // pantalla negra antes de que lleguen los diamantes

        /** ¿Tiene el permiso "Mostrar sobre otras apps"? (para ver el logo aunque se abra otra app) */
        fun canDrawOverApps(context: Context) = Settings.canDrawOverlays(context)

        /** ¿Se está viendo todavía la animación de encendido de Android / de la radio? */
        private fun bootAnimationRunning(): Boolean = try {
            val p = Runtime.getRuntime().exec(arrayOf("getprop", "init.svc.bootanim"))
            val state = p.inputStream.bufferedReader().use { it.readText() }.trim()
            p.waitFor()
            state == "running"
        } catch (e: Exception) {
            false
        }

        /**
         * ¿La radio arrancó desde la última vez que se revisó? Usa el contador de encendidos
         * de Android, así no se repite si la app se cierra y vuelve a abrir sola.
         */
        fun isNewBoot(context: Context): Boolean {
            val prefs = context.getSharedPreferences("general", Context.MODE_PRIVATE)
            val current = bootId(context)
            if (prefs.getString("last_boot", null) == current) return false
            prefs.edit().putString("last_boot", current).apply()
            return true
        }

        private fun bootId(context: Context): String {
            val count = try {
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
            } catch (e: Exception) {
                -1
            }
            if (count >= 0) return "count:$count"
            // Sin contador: hora aproximada del arranque, redondeada a 1 minuto.
            val bootAt = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
            return "time:" + (bootAt / 60_000) + ":" + Build.VERSION.SDK_INT
        }
    }
}

/**
 * Los tres diamantes de Mitsubishi, cada uno entrando desde su lado con un fundido:
 * el de arriba baja, el de la izquierda y el de la derecha suben desde abajo.
 */
private class DiamondsView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LOGO_RED }
    private val path = Path()
    private var t = 0f   // tiempo de la animación en segundos
    private var animator: ValueAnimator? = null

    fun start() {
        animator = ValueAnimator.ofFloat(0f, TOTAL_S).apply {
            duration = (TOTAL_S * 1000).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val k = width / 641f
        for ((i, d) in DIAMONDS.withIndex()) {
            val u = ease((t - i * STAGGER_S) / PIECE_S)
            if (u <= 0f) continue
            paint.alpha = (255 * u).toInt()
            val dx = OFFSETS[i * 2] * (1 - u) * k
            val dy = OFFSETS[i * 2 + 1] * (1 - u) * k
            path.reset()
            path.moveTo(d[0] * k + dx, d[1] * k + dy)
            for (j in 2 until d.size step 2) path.lineTo(d[j] * k + dx, d[j + 1] * k + dy)
            path.close()
            canvas.drawPath(path, paint)
        }
    }

    /** Frena al llegar (curva "ease out"). */
    private fun ease(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return 1 - (1 - c) * (1 - c) * (1 - c)
    }

    private companion object {
        const val LOGO_RED = 0xFFED1C24.toInt()   // rojo del logo original
        const val PIECE_S = 0.55f                 // lo que demora cada diamante
        const val STAGGER_S = 0.25f               // separación entre uno y otro
        const val TOTAL_S = 1.1f
        // Coordenadas del logo original (641 x 555)
        val DIAMONDS = arrayOf(
            floatArrayOf(320f, 0f, 427f, 185f, 320f, 370f, 213f, 185f),
            floatArrayOf(107f, 370f, 320f, 370f, 213f, 555f, 0f, 555f),
            floatArrayOf(320f, 370f, 534f, 370f, 641f, 555f, 427f, 555f)
        )
        // Desde dónde llega cada uno (en las mismas unidades)
        val OFFSETS = floatArrayOf(0f, -120f, -110f, 70f, 110f, 70f)
    }
}
