package org.halo.fleet.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Let an overflowing alert scroll as a whole, including a long title and wrapped actions.
 * Material's weighted body needs a finite height even inside the scroll container. */
@Composable
internal fun Modifier.scrollableDialog(): Modifier = verticalScroll(rememberScrollState()).heightIn(max = 4096.dp)
