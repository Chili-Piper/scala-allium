package com.chilipiper.allium.cli

/** A platform that `juxt/allium-tools` publishes a CLI binary for. */
final case class Target(value: String) extends AnyVal {
  private def windows: Boolean = value.endsWith("-windows-msvc")

  /** The release archive format: `.zip` on Windows, `.tar.gz` elsewhere. */
  private[cli] def archiveExtension: String = if (windows) ".zip" else ".tar.gz"

  /** The name of the binary in the archive. */
  private[cli] def binaryName: String = if (windows) "allium.exe" else "allium"

  override def toString: String = value
}

object Target {
  val LinuxX64: Target = Target("x86_64-unknown-linux-gnu")
  val LinuxArm64: Target = Target("aarch64-unknown-linux-gnu")
  val MacX64: Target = Target("x86_64-apple-darwin")
  val MacArm64: Target = Target("aarch64-apple-darwin")
  val WindowsX64: Target = Target("x86_64-pc-windows-msvc")

  /** The target of this JVM's OS and architecture. */
  def current: Either[AlliumCliError, Target] =
    of(sys.props.getOrElse("os.name", ""), sys.props.getOrElse("os.arch", ""))

  def of(osName: String, osArch: String): Either[AlliumCliError, Target] = {
    val os = osName.toLowerCase
    val arch = osArch match {
      case "amd64" | "x86_64"  => Some("x86_64")
      case "aarch64" | "arm64" => Some("aarch64")
      case _                   => None
    }
    val target = arch.flatMap { a =>
      if (os.contains("linux"))
        Some(Target(s"$a-unknown-linux-gnu"))
      else if (os.contains("mac"))
        Some(Target(s"$a-apple-darwin"))
      else if (os.contains("windows") && a == "x86_64")
        Some(WindowsX64)
      else
        None
    }
    target.toRight(AlliumCliError.UnsupportedPlatform(osName, osArch))
  }
}

/** A CLI version, for example `3.7.2`. */
final case class Version(value: String) extends AnyVal {
  override def toString: String = value
}

/** A SHA-256 digest in lowercase hex. */
final case class Sha256(hex: String) extends AnyVal {
  override def toString: String = hex
}

/** A release of the `allium` CLI with the SHA-256 of each archive. The `SHA256SUMS.txt` of a `juxt/allium-tools`
  * release does not cover the CLI archives, so their checksums are pinned here (or by the caller, for a release this
  * library does not know).
  */
final case class Release(version: Version, checksums: Map[Target, Sha256]) {
  def url(target: Target): String =
    s"https://github.com/juxt/allium-tools/releases/download/v$version/allium-$target${target.archiveExtension}"
}

object Release {

  val v3_6_1: Release = Release(
    Version("3.6.1"),
    Map(
      Target.LinuxX64 -> Sha256("e00c99ae234b10207719257a70e7c2dcad73060864468cd293fb7ad40524e970"),
      Target.LinuxArm64 -> Sha256("e5ce96393db198b4f7d23ccd2494573e753936cc7b03ca1ecbac3cb20f993ff4"),
      Target.MacX64 -> Sha256("db7f387a10f7449dd7da578fdf211fd36b3105f148412788b43aac9b76ccbe1c"),
      Target.MacArm64 -> Sha256("ecfae02fcf8e60475a014944183158ccde4104f6f0223e1bf91f98519fcb19eb"),
      Target.WindowsX64 -> Sha256("bb0da24fd713ae102640c4e0688930be2754027aaaffd96420bf8a83e359e55c"),
    ),
  )

  val v3_7_2: Release = Release(
    Version("3.7.2"),
    Map(
      Target.LinuxX64 -> Sha256("f299548d8401a761ea5059abd202d1918da4c4ec445dc6c62db287755bf961da"),
      Target.LinuxArm64 -> Sha256("6a21afc1347bfcdb82e566ddf696e1e0b5aa56fe4acbc3428bd29f33c00a2465"),
      Target.MacX64 -> Sha256("15bf4e8e46fb76634572a03b90b9ccb7c53bb3a05db8cbd5080634c783911393"),
      Target.MacArm64 -> Sha256("3de3acfbc7874d92c63ce4fbb92ff4333348743471b885ed15318e9401f6fc36"),
      Target.WindowsX64 -> Sha256("11e4860d9f3c14498f52f2266a9c82c94db552b2e89fb8ee4be3ecdc94a07934"),
    ),
  )

  val known: List[Release] = List(v3_6_1, v3_7_2)

  val latest: Release = v3_7_2

  /** The known release of `version`. */
  def find(version: Version): Option[Release] = known.find(_.version == version)
}
