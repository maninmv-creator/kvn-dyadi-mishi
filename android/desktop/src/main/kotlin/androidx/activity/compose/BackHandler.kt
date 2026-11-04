package androidx.activity.compose

import androidx.compose.runtime.Composable

/** На компьютере нет кнопки «Назад» системы: на экранах есть свои кнопки возврата. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = Unit
