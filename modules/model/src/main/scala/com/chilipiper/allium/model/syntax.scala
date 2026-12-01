package com.chilipiper.allium.model

/** `import com.chilipiper.allium.model.syntax._` */
object syntax {

  /** `either.orThrow`: the value, or throws the error itself (same as `either.toTry.get`, without a partial `get`). */
  implicit final class EitherOrThrow[E <: Throwable, A](private val either: Either[E, A]) extends AnyVal {
    def orThrow: A = either.fold(e => throw e, identity)
  }

}
