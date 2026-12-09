package com.tetiana.wind_speed_monitoring.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Адаптивний макет
// Тип вікна визначаємо за доступною шириною за правилами Material 3
// до 600dp це телефон у портреті, до 840dp телефон в альбомі або малий планшет,
// а ширше вже планшет чи десктоп
enum class WindowType { Compact, Medium, Expanded }

fun windowTypeFor(width: Dp): WindowType = when {
    width < 600.dp -> WindowType.Compact
    width < 840.dp -> WindowType.Medium
    else -> WindowType.Expanded
}

// Зовнішні відступи екрана залежать від його розміру
val WindowType.screenPadding: Dp
    get() = when (this) {
        WindowType.Compact -> 24.dp
        WindowType.Medium -> 32.dp
        WindowType.Expanded -> 48.dp
    }

// Максимальна ширина форми, щоб на планшеті поля не розтягувались на весь екран
val FormMaxWidth = 480.dp


// Обгортка для будь-якого екрана, вона вимірює ширину і передає в content тип вікна
// Екрани нічого не знають про пікселі, тільки про тип вікна
@Composable
fun AdaptiveScreen(
    modifier: Modifier = Modifier,
    content: @Composable (WindowType) -> Unit
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        content(windowTypeFor(maxWidth))
    }
}


// Колонка з прокруткою, яка вміє центрувати вміст по вертикалі
// heightIn потрібен тому, що всередині verticalScroll висота необмежена
// і без нього Arrangement.Center не спрацює
@Composable
fun ScrollableColumn(
    modifier: Modifier = Modifier,
    padding: Dp = 0.dp,
    centerVertically: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(padding),
            verticalArrangement = if (centerVertically) Arrangement.Center else Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content
        )
    }
}


// Двопанельний макет
// На вузькому екрані панелі йдуть одна під одною в одній прокрутці,
// на ширшому стоять поруч і кожна прокручується окремо
// Використовується на екранах входу, реєстрації, моніторингу та налаштувань
@Composable
fun AdaptiveTwoPane(
    windowType: WindowType,
    modifier: Modifier = Modifier,
    centerVertically: Boolean = true,
    startPane: @Composable ColumnScope.() -> Unit,
    endPane: @Composable ColumnScope.() -> Unit
) {
    if (windowType == WindowType.Compact) {
        ScrollableColumn(
            modifier = modifier.fillMaxSize(),
            padding = windowType.screenPadding,
            centerVertically = centerVertically
        ) {
            startPane()
            Spacer(Modifier.height(32.dp))
            endPane()
        }
    } else {
        Row(modifier = modifier.fillMaxSize().padding(windowType.screenPadding)) {
            ScrollableColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                centerVertically = true,
                content = startPane
            )
            Spacer(Modifier.width(windowType.screenPadding))
            ScrollableColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                centerVertically = centerVertically,
                content = endPane
            )
        }
    }
}
