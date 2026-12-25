package net.reiga7953.keshin.mod.client.camera

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.resource.CrossFrameResourcePool
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.renderer.LevelTargetBundle
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.Mth
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ExtractBlockOutlineRenderStateEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.client.event.ViewportEvent
import net.reiga7953.keshin.camera.PhotoRig
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.KeshinCamera
import org.lwjgl.glfw.GLFW
import kotlin.math.pow

/**
 * VRChat 風カメラ（設計書「VRChat 風カメラ」）。開いている間は、ゲームの視点そのものをカメラの位置と向きに置き（CameraMixin が [view] を使う）、
 * マウスのつかみを放して、画面（[PhotoCameraOverlay]）のボタン・つまみとドラッグで操作する。画面（Screen）は開かないので、WASD での移動はそのまま効く。
 * 置き方とつまみの値は core の [PhotoRig] が持つ。露出・左右反転・写真は、ワールドと一人称を描いたあと GUI を描く前に行う（GameRendererMixin が [afterLevel] を呼ぶ）
 */
object PhotoCamera {
    /** カメラの画面の GUI の層。開いている間は、これ以外の層（バニラと Keshin のもの）を出さない */
    val LAYER = KeshinMod.id("photo_camera")

    private val FLIP = KeshinMod.id("flip")

    /** タイマーの長さ（tick） */
    const val TIMER_TICKS = 5 * 20

    /** 撮ったときに画面を白く光らせる長さ（ナノ秒） */
    private const val FLASH_NANOS = 300_000_000L

    val rig = PhotoRig()

    var active = false
        private set

    /** タイマーの残り（tick）。数えていなければ -1 */
    var timerTicks = -1
        private set

    /** 次のフレームで撮る */
    private var shootRequested = false

    /** 最後に撮った時刻（System.nanoTime）。撮っていなければ 0 */
    private var flashStart = 0L

    private enum class Drag { NONE, SELF, CAMERA, EXPOSURE, ZOOM }

    private var drag = Drag.NONE
    private var dragButton = -1
    private var lastX = 0.0
    private var lastY = 0.0

    /** 後処理の途中の描画先の置き場。使わなくなった描画先は 3 フレームで消える */
    private val pool = CrossFrameResourcePool(3)

    @JvmStatic
    fun isActive(): Boolean = active

    fun open() {
        val mc = Minecraft.getInstance()
        if (active || mc.player == null) return
        active = true
        timerTicks = -1
        shootRequested = false
        drag = Drag.NONE
        if (mc.gui.screen() == null) mc.mouseHandler.releaseMouse()
    }

    fun close() {
        if (!active) return
        active = false
        timerTicks = -1
        shootRequested = false
        drag = Drag.NONE
        val mc = Minecraft.getInstance()
        if (mc.gui.screen() == null) mc.mouseHandler.grabMouse()
    }

    /** 開いていて、カメラの画面を出しているか（ほかの画面を開いていない） */
    fun showsUi(): Boolean = active && Minecraft.getInstance().gui.screen() == null

    /** 写真の明るさのフラッシュの強さ（0〜1） */
    fun flash(): Float {
        if (flashStart == 0L) return 0f
        val t = (System.nanoTime() - flashStart).toFloat() / FLASH_NANOS
        return if (t >= 1f) 0f else 1f - t
    }

    fun shoot() {
        shootRequested = true
    }

    fun toggleTimer() {
        timerTicks = if (timerTicks >= 0) -1 else TIMER_TICKS
    }

    /** タイマーで数えている秒（切り上げ）。数えていなければ 0 */
    fun timerSeconds(): Int = if (timerTicks < 0) 0 else (timerTicks + 19) / 20

    /** そのフレームのプレイヤー。視点が自分でなければ null（観戦中など） */
    fun subject(partialTick: Float): PhotoRig.Subject? {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return null
        if (mc.cameraEntity !== player) return null
        val eye = player.getEyePosition(partialTick)
        val bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        return PhotoRig.Subject(eye.x, eye.y + KeshinCamera.eyeOffset(player), eye.z, bodyYaw, player.getViewYRot(partialTick), player.getViewXRot(partialTick), player.scale)
    }

    /** CameraMixin から。開いていればカメラの位置と向き */
    @JvmStatic
    fun view(partialTick: Float): PhotoRig.View? {
        if (!active) return null
        return subject(partialTick)?.let { rig.view(it) }
    }

    /** GameRendererMixin から。ワールドと一人称を描いたあと（FXAA の後）、GUI を描く前 */
    @JvmStatic
    fun afterLevel(target: RenderTarget) {
        if (active) {
            val mc = Minecraft.getInstance()
            if (rig.exposureStep != 0) process(exposureId(rig.exposureStep), target)
            if (rig.flip) process(FLIP, target)
            if (shootRequested) {
                shootRequested = false
                Screenshot.grab(mc.gameDirectory, target) { message -> mc.execute { mc.showDebugChat(message) } }
                flashStart = System.nanoTime()
            }
        }
        pool.endFrame()
    }

    private fun exposureId(step: Int) = KeshinMod.id(if (step < 0) "exposure_m${-step}" else "exposure_p$step")

    private fun process(id: Identifier, target: RenderTarget) {
        Minecraft.getInstance().shaderManager.getPostChain(id, LevelTargetBundle.MAIN_TARGETS)?.process(target, pool)
    }

    fun tick() {
        if (!active) return
        val mc = Minecraft.getInstance()
        val player = mc.player
        if (player == null || player.isDeadOrDying) {
            close()
            return
        }
        if (mc.gui.screen() != null) {
            drag = Drag.NONE
        } else if (mc.mouseHandler.isMouseGrabbed) {
            // チャットなどの画面を閉じると、バニラがマウスをつかみ直す
            mc.mouseHandler.releaseMouse()
        }
        if (timerTicks > 0) {
            timerTicks--
            if (timerTicks == 0) {
                timerTicks = -1
                shoot()
            }
        }
    }

    /** フレームの初めに呼ぶ（RenderFrameEvent.Pre）。ドラッグを進める */
    fun frame(partialTick: Float) {
        if (!active) return
        val mc = Minecraft.getInstance()
        val x = mc.mouseHandler.xpos()
        val y = mc.mouseHandler.ypos()
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        if (mc.gui.screen() != null || (dx == 0.0 && dy == 0.0 && drag != Drag.EXPOSURE && drag != Drag.ZOOM)) return
        when (drag) {
            Drag.NONE -> {}
            Drag.SELF -> turnPlayer(dx, dy)
            Drag.CAMERA -> subject(partialTick)?.let { rig.drag(dx, dy, it) }
            Drag.EXPOSURE -> rig.exposureSlider = PhotoCameraOverlay.sliderValue(PhotoCameraOverlay.Slider.EXPOSURE, guiY())
            Drag.ZOOM -> rig.zoomSlider = PhotoCameraOverlay.sliderValue(PhotoCameraOverlay.Slider.ZOOM, guiY())
        }
    }

    /** 左ドラッグで自分の向きを変える。バニラのマウス（MouseHandler.turnPlayer）と同じ感度の式 */
    private fun turnPlayer(dx: Double, dy: Double) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val ss = mc.options.sensitivity().get() * 0.6 + 0.2
        val sens = ss.pow(3) * 8.0
        val xo = dx * sens
        val yo = dy * sens
        player.turn(if (mc.options.invertMouseX().get()) -xo else xo, if (mc.options.invertMouseY().get()) -yo else yo)
    }

    private fun guiX(): Double {
        val mc = Minecraft.getInstance()
        return mc.mouseHandler.getScaledXPos(mc.window)
    }

    private fun guiY(): Double {
        val mc = Minecraft.getInstance()
        return mc.mouseHandler.getScaledYPos(mc.window)
    }

    private fun onMouseButton(e: InputEvent.MouseButton.Pre) {
        if (!showsUi()) return
        e.isCanceled = true
        val mc = Minecraft.getInstance()
        val pressed = e.action == GLFW.GLFW_PRESS
        if (!pressed) {
            if (e.button == dragButton) {
                drag = Drag.NONE
                dragButton = -1
            }
            return
        }
        if (drag != Drag.NONE) return
        lastX = mc.mouseHandler.xpos()
        lastY = mc.mouseHandler.ypos()
        val hit = PhotoCameraOverlay.hit(guiX(), guiY())
        when (e.button) {
            GLFW.GLFW_MOUSE_BUTTON_LEFT -> when (hit) {
                is PhotoCameraOverlay.Control -> press(hit)
                PhotoCameraOverlay.Slider.EXPOSURE -> {
                    startDrag(Drag.EXPOSURE, e.button)
                    rig.exposureSlider = PhotoCameraOverlay.sliderValue(PhotoCameraOverlay.Slider.EXPOSURE, guiY())
                }
                PhotoCameraOverlay.Slider.ZOOM -> {
                    startDrag(Drag.ZOOM, e.button)
                    rig.zoomSlider = PhotoCameraOverlay.sliderValue(PhotoCameraOverlay.Slider.ZOOM, guiY())
                }
                null -> startDrag(Drag.SELF, e.button)
            }
            GLFW.GLFW_MOUSE_BUTTON_RIGHT -> if (hit == null) startDrag(Drag.CAMERA, e.button)
        }
    }

    private fun startDrag(kind: Drag, button: Int) {
        drag = kind
        dragButton = button
    }

    private fun press(control: PhotoCameraOverlay.Control) {
        val mc = Minecraft.getInstance()
        val s = subject(1f)
        when (control) {
            PhotoCameraOverlay.Control.CLOSE -> close()
            PhotoCameraOverlay.Control.GRID -> rig.grid = !rig.grid
            PhotoCameraOverlay.Control.FLIP -> rig.flip = !rig.flip
            PhotoCameraOverlay.Control.SHOOT -> shoot()
            PhotoCameraOverlay.Control.TIMER -> toggleTimer()
            PhotoCameraOverlay.Control.MODE -> rig.toggleMode()
            PhotoCameraOverlay.Control.SPACE -> if (s != null) rig.toggleSpace(s)
            PhotoCameraOverlay.Control.FOLLOW -> rig.follow = !rig.follow
            PhotoCameraOverlay.Control.RESET -> rig.reset()
        }
        mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f))
    }

    private fun onScroll(e: InputEvent.MouseScrollingEvent) {
        if (!showsUi()) return
        e.isCanceled = true
        val mc = Minecraft.getInstance()
        val delta = e.scrollDeltaY
        if (delta == 0.0) return
        val window = mc.window
        val shift = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_SHIFT) || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_SHIFT)
        if (shift) {
            subject(1f)?.let { rig.scaleDistance(PhotoRig.ZOOM_PER_NOTCH.pow(delta), it) }
        } else {
            rig.zoom(delta)
        }
    }

    fun registerEvents(bus: IEventBus) {
        bus.addListener(InputEvent.MouseButton.Pre::class.java) { e -> onMouseButton(e) }
        bus.addListener(InputEvent.MouseScrollingEvent::class.java) { e -> onScroll(e) }
        // ESC はカメラを閉じる（ポーズ画面を開かない）。ウィンドウから外れて開くポーズ画面はそのまま開き、カメラは閉じる
        bus.addListener(ScreenEvent.Opening::class.java) { e ->
            if (!active || e.newScreen !is PauseScreen) return@addListener
            val escape = InputConstants.isKeyDown(Minecraft.getInstance().window, GLFW.GLFW_KEY_ESCAPE)
            close()
            if (escape) e.isCanceled = true
        }
        bus.addListener(ViewportEvent.ComputeFov::class.java) { e ->
            if (active) e.fov = rig.fov
        }
        bus.addListener(ExtractBlockOutlineRenderStateEvent::class.java) { e ->
            if (active) e.isCanceled = true
        }
        bus.addListener(RenderGuiLayerEvent.Pre::class.java) { e ->
            if (showsUi() && e.name != LAYER) e.isCanceled = true
        }
        bus.addListener(ClientPlayerNetworkEvent.LoggingOut::class.java) { _ -> close() }
    }
}
