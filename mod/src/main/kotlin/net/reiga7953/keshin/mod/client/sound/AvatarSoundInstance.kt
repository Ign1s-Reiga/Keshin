package net.reiga7953.keshin.mod.client.sound

import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.resources.sounds.TickableSoundInstance
import net.minecraft.client.sounds.AudioStream
import net.minecraft.client.sounds.SoundBufferLibrary
import net.minecraft.client.sounds.SoundManager
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.valueproviders.ConstantFloat
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.model.SoundClip
import java.util.concurrent.CompletableFuture

/**
 * アバターの音を 1 つ鳴らす。音の中身はリソースパックではなく [AdpcmAudioStream] から流す（流しながら鳴らす音にする）。
 * 大きさと場所は [AvatarSounds] が 1 tick ごとに [set] で決める。距離による小さくなり方は Unity の決まりで [AvatarSounds] が計算するので、
 * Minecraft の距離による小さくなり方は切る（向きによる左右の聞こえ方は Minecraft のまま）
 */
class AvatarSoundInstance(private val clip: SoundClip, private val loopClip: Boolean, pitch: Float, relative: Boolean) :
    AbstractSoundInstance(ID, SoundSource.PLAYERS, SoundInstance.createUnseededRandom()), TickableSoundInstance {

    init {
        this.looping = loopClip
        this.pitch = pitch
        this.volume = 0f
        this.relative = relative
        this.attenuation = SoundInstance.Attenuation.NONE
    }

    override fun resolve(soundManager: SoundManager): WeighedSoundEvents {
        sound = SOUND
        return EVENTS
    }

    /** 遠くて聞こえない（大きさ 0）ときも始められるようにする。近づけば大きくなる */
    override fun canStartSilent(): Boolean = true

    override fun getStream(soundBuffers: SoundBufferLibrary, sound: Sound, looping: Boolean): CompletableFuture<AudioStream> =
        CompletableFuture.completedFuture(AdpcmAudioStream(clip, loopClip))

    override fun isStopped(): Boolean = false

    override fun tick() {}

    /** 場所（[relative] なら聞く人から見た位置）と大きさ（0～1） */
    fun set(x: Double, y: Double, z: Double, volume: Float) {
        this.x = x
        this.y = y
        this.z = z
        this.volume = volume
    }

    companion object {
        private val ID = KeshinMod.id("avatar_sound")
        private val SOUND = Sound(ID, ConstantFloat.of(1f), ConstantFloat.of(1f), 1, Sound.Type.FILE, true, false, 16)
        private val EVENTS = WeighedSoundEvents(ID, null)
    }
}
