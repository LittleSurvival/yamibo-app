package me.thenano.yamibo.yamibo_app.profile.download

import androidx.compose.runtime.Composable

@Composable
internal expect fun rememberLibraryFolderPicker(onPicked: (String, String) -> Unit): () -> Unit
