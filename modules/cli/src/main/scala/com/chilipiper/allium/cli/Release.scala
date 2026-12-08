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

/** A CLI version, for example `3.10.0`. */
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

  /** The gate needs 3.8.0 or later: from 3.8.0, `allium plan` has obligations for surface guarantees and contract
    * invariants, and `allium check` reports an undeclared `param` in `alias/config.param`.
    */
  val v3_10_0: Release = Release(
    Version("3.10.0"),
    Map(
      Target.LinuxX64 -> sha("d5c8d98bd3f49e6889b9cb8e0bfccb1474e20bbbe243f8a6b329f32a6d39f1aa"),
      Target.LinuxArm64 -> sha("1674e45c0d7e4f8853ed734e089f7060dd5223bec2562b19f1cdbb8a8a790963"),
      Target.MacX64 -> sha("559a3c977277733e42c3515fd4897193c2cca931a49c0395e4318464193f9bce"),
      Target.MacArm64 -> sha("0b7e1f5ab43f2e7b4a9ccf5d3409199c0281651e553aac14ec019bf22f0a1d23"),
      Target.WindowsX64 -> sha("9c40c26875d6f63fc4f18b81d730deae0980c6635f3e0cd3125812d09731d406"),
    ),
  )

  val known: List[Release] = List(v3_10_0)

  val latest: Release = v3_10_0

  /** The known release of `version`. */
  def find(version: Version): Option[Release] = known.find(_.version == version)
}
