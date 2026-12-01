package com.chilipiper.allium.cli

import java.net.URI

/** A platform that `juxt/allium-tools` publishes a CLI binary for. */
sealed abstract class Target(val value: String) extends Product with Serializable {
  private def windows: Boolean = value.endsWith("-windows-msvc")

  /** The release archive format: `.zip` on Windows, `.tar.gz` elsewhere. */
  private[cli] def archiveExtension: String = if (windows) ".zip" else ".tar.gz"

  /** The name of the binary in the archive. */
  private[cli] def binaryName: String = if (windows) "allium.exe" else "allium"

  override def toString: String = value
}

object Target {
  case object LinuxX64 extends Target("x86_64-unknown-linux-gnu")
  case object LinuxArm64 extends Target("aarch64-unknown-linux-gnu")
  case object MacX64 extends Target("x86_64-apple-darwin")
  case object MacArm64 extends Target("aarch64-apple-darwin")
  case object WindowsX64 extends Target("x86_64-pc-windows-msvc")

  val all: List[Target] = List(LinuxX64, LinuxArm64, MacX64, MacArm64, WindowsX64)

  /** The target of this JVM's OS and architecture. */
  def current: Either[AlliumCliError, Target] =
    of(sys.props.getOrElse("os.name", ""), sys.props.getOrElse("os.arch", ""))

  def of(osName: String, osArch: String): Either[AlliumCliError, Target] = {
    val os = osName.toLowerCase
    val x64 = Set("amd64", "x86_64").contains(osArch)
    val arm64 = Set("aarch64", "arm64").contains(osArch)
    val target =
      if (os.contains("linux") && x64) Some(LinuxX64)
      else if (os.contains("linux") && arm64) Some(LinuxArm64)
      else if (os.contains("mac") && x64) Some(MacX64)
      else if (os.contains("mac") && arm64) Some(MacArm64)
      else if (os.contains("windows") && x64) Some(WindowsX64)
      else None
    target.toRight(AlliumCliError.UnsupportedPlatform(osName, osArch))
  }
}

/** A CLI version, for example `3.7.2`. */
final case class Version(value: String) {
  require(value.nonEmpty, "a version is not empty")
  override def toString: String = value
}

/** A SHA-256 digest: 64 hex characters, lower-cased. Build one with [[Sha256.parse]]. */
sealed abstract case class Sha256(hex: String) {
  override def toString: String = hex
}

object Sha256 {
  private val Hex = "[0-9a-f]{64}".r

  /** 64 hex characters, in any case. */
  def parse(text: String): Either[String, Sha256] = {
    val hex = text.trim.toLowerCase
    if (Hex.pattern.matcher(hex).matches) Right(new Sha256(hex) {})
    else Left(s"not a SHA-256 (64 hex characters): $text")
  }

  private[cli] def of(bytes: Array[Byte]): Sha256 =
    new Sha256(bytes.map("%02x".format(_)).mkString) {}
}

/** A release of the `allium` CLI with the SHA-256 of each archive. The `SHA256SUMS.txt` of a `juxt/allium-tools`
  * release does not cover the CLI archives, so their checksums are pinned here (or by the caller, for a release this
  * library does not know).
  */
final case class Release(version: Version, checksums: Map[Target, Sha256]) {
  def url(target: Target): URI =
    URI.create(
      s"https://github.com/juxt/allium-tools/releases/download/v$version/allium-$target${target.archiveExtension}",
    )
}

object Release {

  private def sha(hex: String): Sha256 = Sha256.parse(hex).fold(e => throw new IllegalArgumentException(e), identity)

  val v3_6_1: Release = Release(
    Version("3.6.1"),
    Map(
      Target.LinuxX64 -> sha("e00c99ae234b10207719257a70e7c2dcad73060864468cd293fb7ad40524e970"),
      Target.LinuxArm64 -> sha("e5ce96393db198b4f7d23ccd2494573e753936cc7b03ca1ecbac3cb20f993ff4"),
      Target.MacX64 -> sha("db7f387a10f7449dd7da578fdf211fd36b3105f148412788b43aac9b76ccbe1c"),
      Target.MacArm64 -> sha("ecfae02fcf8e60475a014944183158ccde4104f6f0223e1bf91f98519fcb19eb"),
      Target.WindowsX64 -> sha("bb0da24fd713ae102640c4e0688930be2754027aaaffd96420bf8a83e359e55c"),
    ),
  )

  val v3_7_2: Release = Release(
    Version("3.7.2"),
    Map(
      Target.LinuxX64 -> sha("f299548d8401a761ea5059abd202d1918da4c4ec445dc6c62db287755bf961da"),
      Target.LinuxArm64 -> sha("6a21afc1347bfcdb82e566ddf696e1e0b5aa56fe4acbc3428bd29f33c00a2465"),
      Target.MacX64 -> sha("15bf4e8e46fb76634572a03b90b9ccb7c53bb3a05db8cbd5080634c783911393"),
      Target.MacArm64 -> sha("3de3acfbc7874d92c63ce4fbb92ff4333348743471b885ed15318e9401f6fc36"),
      Target.WindowsX64 -> sha("11e4860d9f3c14498f52f2266a9c82c94db552b2e89fb8ee4be3ecdc94a07934"),
    ),
  )

  val known: List[Release] = List(v3_6_1, v3_7_2)

  val latest: Release = v3_7_2

  /** The known release of `version`. */
  def find(version: Version): Option[Release] = known.find(_.version == version)
}
