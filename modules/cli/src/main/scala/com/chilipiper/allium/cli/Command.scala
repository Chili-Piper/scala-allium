package com.chilipiper.allium.cli

/** A CLI command this library runs. */
sealed abstract class Command(val name: String) extends Product with Serializable {
  override def toString: String = name
}

object Command {
  case object Check extends Command("check")
  case object Plan extends Command("plan")
  case object Parse extends Command("parse")
}
