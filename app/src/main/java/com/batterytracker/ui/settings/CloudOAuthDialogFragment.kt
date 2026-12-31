package com.batterytracker.ui.settings

import android.annotation.SuppressLint
import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.setFragmentResult
import com.batterytracker.R
import com.batterytracker.databinding.DialogCloudOauthBinding
import com.batterytracker.sync.CloudOAuthPkce
import com.batterytracker.sync.SyncProvider

/**
 * In-app OAuth 2.0 PKCE login & signup dialog powered by WebView so users sign in or create a
 * Microsoft/cloud account without leaving BatteryTracker.
 */
class CloudOAuthDialogFragment : DialogFragment() {

    private var _binding: DialogCloudOauthBinding? = null
    private val binding get() = _binding!!

    private lateinit var provider: SyncProvider
    private lateinit var authUrl: String
    private lateinit var codeVerifier: String
    private lateinit var clientId: String
    private var delivered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.Theme_BatteryTracker)
        val args = requireArguments()
        val key = args.getString(ARG_PROVIDER_KEY) ?: SyncProvider.ONEDRIVE.key
        provider = SyncProvider.values().firstOrNull { it.key == key } ?: SyncProvider.ONEDRIVE
        authUrl = args.getString(ARG_AUTH_URL).orEmpty()
        codeVerifier = args.getString(ARG_CODE_VERIFIER).orEmpty()
        clientId = args.getString(ARG_CLIENT_ID).orEmpty()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).apply {
            window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogCloudOauthBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Google blocks embedded WebViews (disallowed_useragent); Google auth must use Play Services or external browser PKCE.
        if (provider == SyncProvider.GOOGLE_DRIVE) {
            deliverResult(error = "Embedded WebView is not supported for Google sign-in.")
            dismissAllowingStateLoss()
            return
        }

        binding.tvOauthHeader.text = when (provider) {
            SyncProvider.ONEDRIVE -> "Sign in / Create Microsoft Account"
            SyncProvider.GOOGLE_DRIVE -> "Sign in to Google Drive"
            SyncProvider.LOCAL -> "Account Sign In"
        }
        binding.ivOauthProviderLogo.setImageResource(
            if (provider == SyncProvider.GOOGLE_DRIVE) R.drawable.ic_logo_gdrive else R.drawable.ic_logo_onedrive
        )

        binding.btnCloseOauth.setOnClickListener {
            deliverResult(error = "Sign-in cancelled")
            dismissAllowingStateLoss()
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(binding.webviewOauth, true)

        binding.webviewOauth.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
        }

        binding.webviewOauth.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val b = _binding ?: return
                b.progressOauthWeb.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }

        binding.webviewOauth.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                return handlePossibleRedirect(url)
            }

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url.isNullOrBlank()) return false
                return handlePossibleRedirect(url)
            }
        }

        if (authUrl.isNotBlank()) {
            binding.webviewOauth.loadUrl(authUrl)
        }
    }

    private fun handlePossibleRedirect(url: String): Boolean {
        val parsed = CloudOAuthPkce.extractAuthCodeFromRedirect(url) ?: return false
        parsed.onSuccess { code ->
            deliverResult(code = code)
        }.onFailure { err ->
            deliverResult(error = err.localizedMessage ?: "Authorization failed")
        }
        dismissAllowingStateLoss()
        return true
    }

    private fun deliverResult(code: String? = null, error: String? = null) {
        if (delivered) return
        delivered = true
        setFragmentResult(
            RESULT_KEY_OAUTH,
            bundleOf(
                EXTRA_PROVIDER_KEY to provider.key,
                EXTRA_AUTH_CODE to code,
                EXTRA_CODE_VERIFIER to codeVerifier,
                EXTRA_CLIENT_ID to clientId,
                EXTRA_ERROR to error
            )
        )
    }

    override fun onDestroyView() {
        binding.webviewOauth.stopLoading()
        binding.webviewOauth.destroy()
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val RESULT_KEY_OAUTH = "cloud_oauth_result"
        const val EXTRA_PROVIDER_KEY = "provider_key"
        const val EXTRA_AUTH_CODE = "auth_code"
        const val EXTRA_CODE_VERIFIER = "code_verifier"
        const val EXTRA_CLIENT_ID = "client_id"
        const val EXTRA_ERROR = "error"

        private const val ARG_PROVIDER_KEY = "arg_provider"
        private const val ARG_AUTH_URL = "arg_auth_url"
        private const val ARG_CODE_VERIFIER = "arg_verifier"
        private const val ARG_CLIENT_ID = "arg_client_id"

        fun newInstance(
            provider: SyncProvider,
            authUrl: String,
            codeVerifier: String,
            clientId: String
        ): CloudOAuthDialogFragment {
            return CloudOAuthDialogFragment().apply {
                arguments = bundleOf(
                    ARG_PROVIDER_KEY to provider.key,
                    ARG_AUTH_URL to authUrl,
                    ARG_CODE_VERIFIER to codeVerifier,
                    ARG_CLIENT_ID to clientId
                )
            }
        }
    }
}
