package com.yoshi0311.cooler

import android.app.Application
import com.yoshi0311.cooler.data.net.Notifier
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class CoolerApp : Application() {
    /** 프로세스가 살아 있는 동안 알림 담당이 늘 깨어 있게 붙든다 */
    @Inject lateinit var notifier: Notifier

    /** PC 의 인증서 암호 물음에 화면이 꺼져 있어도(연결 유지 중) 답하도록 늘 깨어 있게 붙든다 */
    @Inject lateinit var neis: com.yoshi0311.cooler.data.net.NeisSrv
}
