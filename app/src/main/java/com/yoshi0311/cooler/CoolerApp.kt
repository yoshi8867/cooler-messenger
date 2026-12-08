package com.yoshi0311.cooler

import android.app.Application
import com.yoshi0311.cooler.data.Rag
import com.yoshi0311.cooler.data.net.Notifier
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class CoolerApp : Application() {
    /** 프로세스가 살아 있는 동안 알림 담당이 늘 깨어 있게 붙든다 */
    @Inject lateinit var notifier: Notifier
    /** 화면을 안 열어도(알림만 켜 둔 채로도) 새 메시지를 뜻 벡터로 바꿔 둔다 */
    @Inject lateinit var rag: Rag
}
