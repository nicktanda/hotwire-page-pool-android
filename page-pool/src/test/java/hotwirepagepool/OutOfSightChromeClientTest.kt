package hotwirepagepool

import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import dev.hotwire.core.turbo.session.Session
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Dialogs, permission prompts and pickers only come from the page the person is using, while the pool is on. */
@RunWith(RobolectricTestRunner::class)
class OutOfSightChromeClientTest {
    private val inbox = "https://app.example.com/app/inbox"

    private lateinit var fragment: PagePoolWebFragment
    private lateinit var pool: PagePool
    private lateinit var session: Session
    private lateinit var client: PagePoolWebFragment.OutOfSightChromeClient

    @Before
    fun setUp() {
        pool = mockk()
        every { pool.switchedOn } returns true
        fragment = mockk()
        every { fragment getProperty "pagePool" } returns pool
        every { fragment.isOnScreen() } returns true
        every { fragment.isInUse() } returns true
        session = mockk(relaxed = true)
        client = PagePoolWebFragment.OutOfSightChromeClient(fragment, session)
    }

    private fun outOfSight() {
        every { fragment.isOnScreen() } returns false
        every { fragment.isInUse() } returns false
    }

    /** Every page the person taps loads behind the one on screen first, so a page that asks as it loads asks from there. */
    private fun loadingBehind() {
        every { fragment.isOnScreen() } returns false
        every { fragment.isInUse() } returns true
    }

    private fun imagePicker(): FileChooserParams = mockk<FileChooserParams>().also { params ->
        every { params.acceptTypes } returns arrayOf("image/*")
        every { params.isCaptureEnabled } returns false
    }

    @Test
    fun `the page on screen opens its own file picker`() {
        val picked = mockk<ValueCallback<Array<Uri>>>(relaxUnitFun = true)

        client.onShowFileChooser(mockk<WebView>(), picked, imagePicker())

        verify { session.fileChooserDelegate.onShowFileChooser(any(), any()) }
        verify(exactly = 0) { picked.onReceiveValue(null) }
    }

    @Test
    fun `with the pool off, a page not counted on screen still opens its file picker, as before the pool`() {
        every { pool.switchedOn } returns false
        outOfSight()
        val picked = mockk<ValueCallback<Array<Uri>>>(relaxUnitFun = true)

        client.onShowFileChooser(mockk<WebView>(), picked, imagePicker())

        verify { session.fileChooserDelegate.onShowFileChooser(any(), any()) }
        verify(exactly = 0) { picked.onReceiveValue(null) }
    }

    @Test
    fun `a page out of sight has its dialogs dismissed rather than shown over another page`() {
        outOfSight()
        val alert = mockk<JsResult>(relaxUnitFun = true)
        val confirm = mockk<JsResult>(relaxUnitFun = true)
        val prompt = mockk<JsPromptResult>(relaxUnitFun = true)

        assertTrue(client.onJsAlert(mockk(), inbox, "Saved", alert))
        assertTrue(client.onJsConfirm(mockk(), inbox, "Sure?", confirm))
        assertTrue(client.onJsPrompt(mockk(), inbox, "Name?", "", prompt))

        verify { alert.cancel() }
        verify { confirm.cancel() }
        verify { prompt.cancel() }
    }

    @Test
    fun `a page out of sight leaves without asking, so the app can load another page into it`() {
        outOfSight()
        val result = mockk<JsResult>(relaxUnitFun = true)

        assertTrue(client.onJsBeforeUnload(mockk(), inbox, "Leave page?", result))

        verify { result.confirm() }
        verify(exactly = 0) { result.cancel() }
    }

    @Test
    fun `a page out of sight is refused the person's location without asking`() {
        outOfSight()
        val callback = mockk<GeolocationPermissions.Callback>(relaxUnitFun = true)

        client.onGeolocationPermissionsShowPrompt("https://app.example.com", callback)

        verify { callback.invoke("https://app.example.com", false, false) }
    }

    @Test
    fun `a page out of sight is refused the camera without asking`() {
        outOfSight()
        val request = mockk<PermissionRequest>(relaxUnitFun = true)
        every { request.resources } returns arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)

        client.onPermissionRequest(request)

        verify { request.deny() }
        verify(exactly = 0) { request.grant(any()) }
    }

    @Test
    fun `a page out of sight can't open a file picker over another page`() {
        outOfSight()
        val picked = mockk<ValueCallback<Array<Uri>>>(relaxUnitFun = true)

        assertTrue(client.onShowFileChooser(mockk<WebView>(), picked, imagePicker()))

        verify { picked.onReceiveValue(null) }
        verify(exactly = 0) { session.fileChooserDelegate.onShowFileChooser(any(), any()) }
    }

    @Test
    fun `the page loading behind still can't put a dialog or file picker over the page on screen`() {
        loadingBehind()
        val alert = mockk<JsResult>(relaxUnitFun = true)
        val picked = mockk<ValueCallback<Array<Uri>>>(relaxUnitFun = true)

        assertTrue(client.onJsAlert(mockk(), "https://app.example.com/app/forms/new", "Saved", alert))
        assertTrue(client.onShowFileChooser(mockk<WebView>(), picked, imagePicker()))

        verify { alert.cancel() }
        verify { picked.onReceiveValue(null) }
    }
}
