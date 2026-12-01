package com.chilipiper.allium.circe

/** Text that is not the expected JSON. The cause is the jawn parsing or circe decoding failure, when there is one. */
final class AlliumJsonError private[circe] (message: String, cause: Throwable = null) extends Exception(message, cause)
