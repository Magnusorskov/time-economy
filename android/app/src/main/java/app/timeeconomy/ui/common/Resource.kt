package app.timeeconomy.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class Resource<out T>(val status: Status, val data: T? = null, val error: Throwable? = null) {
    enum class Status { LOADING, SUCCESS, ERROR }

    companion object {
        fun <T> loading(data: T? = null) = Resource(Status.LOADING, data)
        fun <T> success(data: T) = Resource(Status.SUCCESS, data)
        fun <T> error(error: Throwable, data: T? = null) = Resource(Status.ERROR, data, error)
    }
}

@Composable
fun <T : Any> ScreenResourceNotNull(
    resource: Resource<T>,
    modifier: Modifier = Modifier,
    successContent: @Composable (T) -> Unit,
) {
    val data = resource.data
    when {
        data != null -> successContent(data)
        resource.status == Resource.Status.ERROR -> Box(modifier.fillMaxSize(), Alignment.Center) {
            ErrorText(resource.error)
        }
        else -> Box(modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    }
}

@Composable
fun <T : Any> ContentResourceNotNull(
    resource: Resource<T>,
    modifier: Modifier = Modifier,
    successContent: @Composable (T) -> Unit,
) {
    AnimatedContent(targetState = resource, modifier = modifier, label = "resource") { r ->
        val data = r.data
        when {
            data != null -> successContent(data)
            r.status == Resource.Status.ERROR -> ErrorText(r.error)
            else -> Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

fun <T : Any> LazyListScope.resourceNotNull(
    resource: Resource<T>,
    successContent: LazyListScope.(T) -> Unit,
) {
    val data = resource.data
    when {
        data != null -> successContent(data)
        resource.status == Resource.Status.ERROR -> item { ErrorText(resource.error) }
        else -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() } }
    }
}

@Composable
private fun ErrorText(error: Throwable?) {
    Text(
        text = error?.message ?: "Something went wrong",
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(16.dp),
    )
}
