package app.manyak.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Primitive — 팔레트. 시맨틱이 가리키는 단계만 둔다.
// private 이므로 화면 코드에서 직접 참조할 수 없다. 화면은 아래 시맨틱 이름만 쓴다.
private val Gray0 = Color(0xFFFFFFFF)

/** 눌림 리플 색·농도. 검정 6% — 순백 위에서 `Gray100`(#F5F5F5) 근처가 되도록 잡은 값이다. */
private val PressedOverlayLight = Color(0x0F000000)

/** 눌림 리플 색·농도(다크). 흰 8% — 어두운 표면에서 한 단계 밝아지는 정도가 라이트와 비슷하게 읽힌다. */
private val PressedOverlayDark = Color(0x14FFFFFF)
private val Gray50 = Color(0xFFFCFCFC)
private val Gray100 = Color(0xFFF5F5F5)
private val Gray150 = Color(0xFFEEEEEE)
private val Gray250 = Color(0xFFB9B9B9)
private val Gray300 = Color(0xFF9F9F9F)
private val Gray350 = Color(0xFF969696)
private val Gray400 = Color(0xFF8D8D8D)
private val Gray500 = Color(0xFF7E7E7E)
private val Gray550 = Color(0xFF747474)
private val Gray650 = Color(0xFF666666)
private val Gray750 = Color(0xFF575757)
private val Gray800 = Color(0xFF3A3A3A)
private val Gray850 = Color(0xFF2C2C2C)
private val Gray900 = Color(0xFF1F1F1F)
private val Gray950 = Color(0xFF131313)

private val Green50 = Color(0xFFE8F8EE)
private val Green400 = Color(0xFF58C58F)
private val Green600 = Color(0xFF05A66B)
private val Green700 = Color(0xFF00995F)
private val Green800 = Color(0xFF00804B)
private val Green900 = Color(0xFF006034)
private val Green950 = Color(0xFF00411F)

private val Red50 = Color(0xFFFFECE8)
private val Red400 = Color(0xFFFF7669)
private val Red700 = Color(0xFFE23531)
private val Red800 = Color(0xFFC1191C)
private val Red900 = Color(0xFF95000A)
private val Red950 = Color(0xFF6A0000)

private val Amber50 = Color(0xFFFDF2E2)
private val Amber400 = Color(0xFFE09E32)
private val Amber700 = Color(0xFFB66E00)
private val Amber800 = Color(0xFF9A5700)
private val Amber950 = Color(0xFF512600)

private val Blue50 = Color(0xFFE9F5FF)
private val Blue400 = Color(0xFF6BB1FD)
private val Blue700 = Color(0xFF2F82D6)
private val Blue800 = Color(0xFF186AB7)
private val Blue950 = Color(0xFF003364)

/**
 * Semantic — 화면 코드가 쓰는 유일한 색 층. 이름은 토큰 정본과 1:1로 대응한다
 * (`color.text.subtle` → [textSubtle], `elevation.surface` → [surface]).
 *
 * 조합 제약은 토큰 빌드가 명도 대비로 검증했다. 특히 다음 두 조합은 쓰지 않는다.
 * - [textSubtlest]를 [backgroundNeutral] 계열 위에 — 4.5:1 미만이다. [textSubtle]을 쓴다.
 * - [textDisabled]를 읽어야 하는 텍스트에 — 배경색 위에서도 3:1 미만이다.
 *
 * [textNarration]은 [textSubtlest]와 라이트에서 같은 값이지만 **따로 둔다** — 서사의 상황 묘사는
 * 본문과 함께 읽는 글이라 약한 보조 텍스트보다 밝아야 하고, 다크에서 그 차이가 드러난다.
 */
@Immutable
data class ManyakColors(
    val brand: Color,
    val text: Color,
    val textSubtle: Color,
    val textSubtlest: Color,
    val textNarration: Color,
    val textDisabled: Color,
    val textInverse: Color,
    val textBrand: Color,
    val textDanger: Color,
    val textWarning: Color,
    val textInformation: Color,
    /** [textSubtlest] 대기 문구 위를 지나가는 글자 시머 띠. 라이트는 글자를 옅게 비우고 다크는 밝게 띄운다. */
    val textSubtlestShimmer: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val backgroundNeutral: Color,
    val backgroundNeutralPressed: Color,
    /** 시트처럼 떠 있는 표면 위의 보조 채움. 다크에서 [backgroundNeutral] 은 [surfaceRaised] 와 같아 묻힌다. */
    val backgroundNeutralRaised: Color,
    /**
     * 눌림 리플의 색과 농도. 알파가 곧 리플의 눌림 농도라, 흰 행에서는 보조 배경 눌림 색에 가깝게
     * 어두워지고 표지 위에서는 옅은 스크림이 된다.
     */
    val overlayPressed: Color,
    val imageViewerScrim: Color,
    /** 표지 아래에 붙는 검은 글 영역과 표지를 그 검정으로 잇는 덮개. 그림 위라 라이트와 다크가 같다. */
    val imageCaption: Color,
    /** [imageCaption] 위 글자 */
    val textOnImage: Color,
    /** [imageCaption] 위 보조 글자 */
    val textOnImageSubtle: Color,
    /** [imageCaption] 위 반투명 채움. 탐색 타일의 장르 뱃지 바탕 */
    val backgroundOnImage: Color,
    /** 채팅 안내 투어의 딤. 하이라이트한 버튼만 뚫어 두므로 뒤 화면이 무엇인지는 읽혀야 한다. */
    val tourScrim: Color,
    val backgroundBrandBold: Color,
    val backgroundBrandBoldPressed: Color,
    val backgroundBrandSubtle: Color,
    val backgroundDangerBold: Color,
    val backgroundDangerBoldPressed: Color,
    val backgroundDangerSubtle: Color,
    val backgroundWarningSubtle: Color,
    val backgroundInformationSubtle: Color,
    val backgroundDisabled: Color,
    val border: Color,
    val borderStrong: Color,
    /** 바탕과 같은 색으로 떠 있는 안내 카드의 경계. 딤 위에서 카드가 묻히는 다크에만 보이고 라이트는 투명이다. */
    val borderOverlay: Color,
    val borderInput: Color,
    val borderBrand: Color,
    val borderDanger: Color,
    val borderWarning: Color,
    val borderInformation: Color,
    val borderFocused: Color,
    val stepIndicatorActive: Color,
    val progressIndicator: Color,
)

internal val ManyakLightColors =
    ManyakColors(
        brand = Green600,
        text = Gray950,
        textSubtle = Gray750,
        textSubtlest = Gray550,
        textNarration = Gray550,
        textDisabled = Gray350,
        textInverse = Gray0,
        textBrand = Green800,
        textDanger = Red800,
        textWarning = Amber800,
        textInformation = Blue800,
        textSubtlestShimmer = Gray550.copy(alpha = 0.2f),
        surface = Gray50,
        surfaceRaised = Gray0,
        backgroundNeutral = Gray100,
        backgroundNeutralPressed = Gray150,
        backgroundNeutralRaised = Gray100,
        overlayPressed = PressedOverlayLight,
        imageViewerScrim = Color.Black.copy(alpha = 0.92f),
        tourScrim = Color.Black.copy(alpha = 0.5f),
        imageCaption = Color.Black,
        textOnImage = Color.White,
        textOnImageSubtle = Color.White.copy(alpha = 0.8f),
        backgroundOnImage = Color.White.copy(alpha = 0.15f),
        backgroundBrandBold = Green800,
        backgroundBrandBoldPressed = Green900,
        backgroundBrandSubtle = Green50,
        backgroundDangerBold = Red800,
        backgroundDangerBoldPressed = Red900,
        backgroundDangerSubtle = Red50,
        backgroundWarningSubtle = Amber50,
        backgroundInformationSubtle = Blue50,
        backgroundDisabled = Gray150,
        border = Gray150,
        borderStrong = Gray250,
        borderOverlay = Color.Transparent,
        borderInput = Gray400,
        borderBrand = Green700,
        borderDanger = Red700,
        borderWarning = Amber700,
        borderInformation = Blue700,
        borderFocused = Green700,
        stepIndicatorActive = Gray300,
        progressIndicator = Gray400,
    )

internal val ManyakDarkColors =
    ManyakColors(
        brand = Green600,
        text = Gray50,
        textSubtle = Gray250,
        textSubtlest = Gray400,
        textNarration = Gray250,
        textDisabled = Gray500,
        textInverse = Gray0,
        textBrand = Green400,
        textDanger = Red400,
        textWarning = Amber400,
        textInformation = Blue400,
        textSubtlestShimmer = Gray50,
        surface = Gray950,
        surfaceRaised = Gray900,
        backgroundNeutral = Gray900,
        backgroundNeutralPressed = Gray750,
        backgroundNeutralRaised = Gray850,
        overlayPressed = PressedOverlayDark,
        imageViewerScrim = Color.Black.copy(alpha = 0.92f),
        tourScrim = Color.Black.copy(alpha = 0.5f),
        imageCaption = Color.Black,
        textOnImage = Color.White,
        textOnImageSubtle = Color.White.copy(alpha = 0.8f),
        backgroundOnImage = Color.White.copy(alpha = 0.15f),
        backgroundBrandBold = Green800,
        backgroundBrandBoldPressed = Green900,
        backgroundBrandSubtle = Green950,
        backgroundDangerBold = Red800,
        backgroundDangerBoldPressed = Red900,
        backgroundDangerSubtle = Red950,
        backgroundWarningSubtle = Amber950,
        backgroundInformationSubtle = Blue950,
        backgroundDisabled = Gray800,
        border = Gray850,
        borderStrong = Gray800,
        borderOverlay = Gray850,
        borderInput = Gray650,
        borderBrand = Green400,
        borderDanger = Red400,
        borderWarning = Amber400,
        borderInformation = Blue400,
        borderFocused = Green400,
        stepIndicatorActive = Gray650,
        progressIndicator = Gray400,
    )
