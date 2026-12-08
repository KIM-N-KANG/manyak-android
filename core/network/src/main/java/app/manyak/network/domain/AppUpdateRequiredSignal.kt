package app.manyak.network.domain

/** 서버가 이 앱 버전의 요청을 426으로 거절했다. 받은 쪽은 닫을 수 없는 업데이트 화면을 띄운다. */
fun interface AppUpdateRequiredSignal {
    fun onAppUpdateRequired()
}
