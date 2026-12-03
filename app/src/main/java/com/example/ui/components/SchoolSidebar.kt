package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Class
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Class
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.i18n.HorizonStrings
import com.example.ui.i18n.LocalHorizonStrings
import com.example.ui.navigation.AppRoute
import com.example.ui.theme.LogoutRed
import com.example.ui.theme.SidebarActiveEnd
import com.example.ui.theme.SidebarActiveStart
import com.example.ui.theme.SidebarInactiveText
import com.example.ui.theme.SidebarNavyBottom
import com.example.ui.theme.SidebarNavyTop

data class SidebarNavItem(
    val route: AppRoute,
    val labelSelector: (HorizonStrings) -> String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

val HorizonSidebarItems = listOf(
    SidebarNavItem(AppRoute.CheckIn, { it.navCheckIn }, Icons.Rounded.Fingerprint, Icons.Outlined.Fingerprint, "nav_checkin"),
    SidebarNavItem(AppRoute.Dashboard, { it.navDashboard }, Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    SidebarNavItem(AppRoute.Students, { it.navStudents }, Icons.Rounded.Groups, Icons.Outlined.Groups, "nav_students"),
    SidebarNavItem(AppRoute.Classes, { it.navClasses }, Icons.Rounded.Class, Icons.Outlined.Class, "nav_classes"),
    SidebarNavItem(AppRoute.History, { it.navHistory }, Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
    SidebarNavItem(AppRoute.Statistics, { it.navStatistics }, Icons.Rounded.BarChart, Icons.Outlined.BarChart, "nav_statistics"),
    SidebarNavItem(AppRoute.TvDisplay, { it.navTvDisplay }, Icons.Rounded.Tv, Icons.Outlined.Tv, "nav_tv"),
    SidebarNavItem(AppRoute.Settings, { it.navSettings }, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
fun SchoolSidebar(
    currentRoute: AppRoute,
    schoolDisplayName: String,
    onNavigate: (AppRoute) -> Unit,
    onKioskToggle: () -> Unit,
    isKioskLocked: Boolean,
    modifier: Modifier = Modifier
) {
    val strings = LocalHorizonStrings.current
    val resolvedSchoolName = schoolDisplayName.ifBlank { strings.appName }
    Column(
        modifier = modifier
            .width(228.dp)
            .fillMaxHeight()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(SidebarNavyTop, SidebarNavyBottom)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            // School Brand Header matching prototype
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.School,
                        contentDescription = resolvedSchoolName,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = strings.schoolSubtitle,
                        color = SidebarInactiveText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = resolvedSchoolName,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Nav items
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HorizonSidebarItems.forEach { item ->
                    val isSelected = currentRoute == item.route
                    val itemLabel = item.labelSelector(strings)
                    val pillModifier = if (isSelected) {
                        Modifier
                            .fillMaxWidth()
                            .shadow(8.dp, RoundedCornerShape(14.dp), ambientColor = SidebarActiveStart)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(SidebarActiveStart, SidebarActiveEnd)
                                )
                            )
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                    }

                    Row(
                        modifier = pillModifier
                            .minimumInteractiveComponentSize()
                            .testTag(item.testTag)
                            .clickable { onNavigate(item.route) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = itemLabel,
                            tint = if (isSelected) Color.White else SidebarInactiveText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = itemLabel,
                            color = if (isSelected) Color.White else SidebarInactiveText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Bottom logout / Kiosk mode toggle matching prototype red "Déconnexion"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .minimumInteractiveComponentSize()
                .testTag("nav_logout_kiosk")
                .clickable { onKioskToggle() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.PowerSettingsNew,
                contentDescription = if (isKioskLocked) strings.unlockAdminDesc else strings.navLogout,
                tint = LogoutRed,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = if (isKioskLocked) strings.navAdminMode else strings.navLogout,
                color = LogoutRed,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
