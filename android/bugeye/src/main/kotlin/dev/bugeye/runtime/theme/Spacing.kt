package dev.bugeye.runtime.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Fixed-height gaps, e.g. `VGap.H8()`. */
internal object VGap {
    @Composable fun H2() = Spacer(Modifier.height(2.dp))
    @Composable fun H4() = Spacer(Modifier.height(4.dp))
    @Composable fun H6() = Spacer(Modifier.height(6.dp))
    @Composable fun H8() = Spacer(Modifier.height(8.dp))
    @Composable fun H10() = Spacer(Modifier.height(10.dp))
    @Composable fun H12() = Spacer(Modifier.height(12.dp))
    @Composable fun H14() = Spacer(Modifier.height(14.dp))
    @Composable fun H16() = Spacer(Modifier.height(16.dp))
    @Composable fun H18() = Spacer(Modifier.height(18.dp))
    @Composable fun H20() = Spacer(Modifier.height(20.dp))
    @Composable fun H22() = Spacer(Modifier.height(22.dp))
    @Composable fun H24() = Spacer(Modifier.height(24.dp))
    @Composable fun H26() = Spacer(Modifier.height(26.dp))
    @Composable fun H28() = Spacer(Modifier.height(28.dp))
    @Composable fun H30() = Spacer(Modifier.height(30.dp))
    @Composable fun H32() = Spacer(Modifier.height(32.dp))
    @Composable fun H34() = Spacer(Modifier.height(34.dp))
    @Composable fun H36() = Spacer(Modifier.height(36.dp))
    @Composable fun H38() = Spacer(Modifier.height(38.dp))
    @Composable fun H40() = Spacer(Modifier.height(40.dp))
    @Composable fun H42() = Spacer(Modifier.height(42.dp))
    @Composable fun H44() = Spacer(Modifier.height(44.dp))
    @Composable fun H46() = Spacer(Modifier.height(46.dp))
    @Composable fun H48() = Spacer(Modifier.height(48.dp))
    @Composable fun H64() = Spacer(Modifier.height(64.dp))
    @Composable fun H180() = Spacer(Modifier.height(180.dp))
    @Composable fun Custom(dp: Dp) = Spacer(Modifier.height(dp))
}

/** Fixed-width gaps, e.g. `HGap.W8()`. */
internal object HGap {
    @Composable fun W2() = Spacer(Modifier.width(2.dp))
    @Composable fun W4() = Spacer(Modifier.width(4.dp))
    @Composable fun W6() = Spacer(Modifier.width(6.dp))
    @Composable fun W8() = Spacer(Modifier.width(8.dp))
    @Composable fun W10() = Spacer(Modifier.width(10.dp))
    @Composable fun W12() = Spacer(Modifier.width(12.dp))
    @Composable fun W14() = Spacer(Modifier.width(14.dp))
    @Composable fun W16() = Spacer(Modifier.width(16.dp))
    @Composable fun W18() = Spacer(Modifier.width(18.dp))
    @Composable fun W20() = Spacer(Modifier.width(20.dp))
    @Composable fun W22() = Spacer(Modifier.width(22.dp))
    @Composable fun W24() = Spacer(Modifier.width(24.dp))
    @Composable fun W26() = Spacer(Modifier.width(26.dp))
    @Composable fun W28() = Spacer(Modifier.width(28.dp))
    @Composable fun W30() = Spacer(Modifier.width(30.dp))
    @Composable fun W32() = Spacer(Modifier.width(32.dp))
    @Composable fun W34() = Spacer(Modifier.width(34.dp))
    @Composable fun W36() = Spacer(Modifier.width(36.dp))
    @Composable fun W38() = Spacer(Modifier.width(38.dp))
    @Composable fun W40() = Spacer(Modifier.width(40.dp))
    @Composable fun W42() = Spacer(Modifier.width(42.dp))
    @Composable fun W44() = Spacer(Modifier.width(44.dp))
    @Composable fun W46() = Spacer(Modifier.width(46.dp))
    @Composable fun W48() = Spacer(Modifier.width(48.dp))
    @Composable fun W64() = Spacer(Modifier.width(64.dp))
    @Composable fun Custom(dp: Dp) = Spacer(Modifier.width(dp))
}
