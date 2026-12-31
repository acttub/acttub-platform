package com.acttub.morerequests

import android.app.Application
import android.content.Context
import com.facebook.react.modules.network.OkHttpClientProvider
import expo.modules.core.interfaces.ApplicationLifecycleListener
import expo.modules.core.interfaces.Package
import okhttp3.Dispatcher

/**
 * 한 서버에 동시에 보내는 요청의 한도를 올린다. OkHttp 의 기본값은 5개라, 앱을 켤 때처럼 요청이 스무 개 넘게 나가면 줄을 선다.
 * 서버와는 연결 하나에 여러 요청을 싣는 HTTP/2 로 이야기하므로 연결이 늘지는 않는다.
 *
 * React Native 는 요청과 그림, 웹소켓마다 이 자리에서 통신 부품을 따로 만든다. 답을 기기에 저장하는 폴더는 달지 않는다 — OkHttp 는
 * 폴더 하나를 부품 둘이 함께 쓰지 못하게 하고, 서버의 답은 어차피 저장하지 않는 답이다.
 */
class RequestLimitPackage : Package {
  override fun createApplicationLifecycleListeners(context: Context): List<ApplicationLifecycleListener> =
    listOf(object : ApplicationLifecycleListener {
      override fun onCreate(application: Application) {
        OkHttpClientProvider.setOkHttpClientFactory {
          OkHttpClientProvider.createClientBuilder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 32 })
            .build()
        }
      }
    })
}
