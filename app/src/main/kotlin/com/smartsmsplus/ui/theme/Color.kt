package com.smartsmsplus.ui.theme

import androidx.compose.ui.graphics.Color
import com.smartsmsplus.domain.model.Category

object SmartSmsColors {
    // AMOLED Black dark surfaces
    val DarkBackground = Color(0xFF000000)
    val DarkSurfaceContainer = Color(0xFF121417)
    val DarkBubbleIn = Color(0xFF16181C)
    val DarkBubbleOut = Color(0xFF133A63)
    val DarkOutlineSubtle = Color(0xFF1F2329)
    val DarkTextPrimary = Color(0xFFF1F3F5)
    val DarkTextSecondary = Color(0xFF9AA0A6)
    val DarkPrimaryAccent = Color(0xFF4C9AFF)

    // Light surfaces
    val LightBackground = Color(0xFFFFFFFF)
    val LightSurfaceContainer = Color(0xFFF1F4F8)
    val LightBubbleIn = Color(0xFFF1F4F8)
    val LightBubbleOut = Color(0xFFD7E7FF)
    val LightOutlineSubtle = Color(0xFFE3E7EE)
    val LightTextPrimary = Color(0xFF14171A)
    val LightTextSecondary = Color(0xFF5F6368)
    val LightPrimaryAccent = Color(0xFF1A73E8)

    // Swipe affordance
    val DestructiveDark = Color(0xFF7A1F24)
    val DestructiveLight = Color(0xFFD93025)
}

data class CategoryAvatarColors(
    val fill: Color,
    val glyph: Color
)

fun categoryAvatarColors(category: Category, isDark: Boolean): CategoryAvatarColors =
    if (isDark) {
        when (category) {
            Category.PERSONAL -> CategoryAvatarColors(Color(0xFF162E47), Color(0xFF7CB9FF))
            Category.TRANSACTIONS -> CategoryAvatarColors(Color(0xFF123326), Color(0xFF66D9A3))
            Category.OTP -> CategoryAvatarColors(Color(0xFF3B2908), Color(0xFFFFC04D))
            Category.OTHERS -> CategoryAvatarColors(Color(0xFF11323A), Color(0xFF5FD4E6))
            Category.PROMOTIONS -> CategoryAvatarColors(Color(0xFF2B1B3D), Color(0xFFC999FF))
            Category.SPAM -> CategoryAvatarColors(Color(0xFF22252A), Color(0xFF9AA0A6))
        }
    } else {
        when (category) {
            Category.PERSONAL -> CategoryAvatarColors(Color(0xFFDCEBFF), Color(0xFF1456A8))
            Category.TRANSACTIONS -> CategoryAvatarColors(Color(0xFFD8F3E5), Color(0xFF0D6E43))
            Category.OTP -> CategoryAvatarColors(Color(0xFFFFEDC2), Color(0xFF9A5B00))
            Category.OTHERS -> CategoryAvatarColors(Color(0xFFD6F2F6), Color(0xFF006978))
            Category.PROMOTIONS -> CategoryAvatarColors(Color(0xFFEFE3FF), Color(0xFF6A2C91))
            Category.SPAM -> CategoryAvatarColors(Color(0xFFE9ECEF), Color(0xFF5F6368))
        }
    }
