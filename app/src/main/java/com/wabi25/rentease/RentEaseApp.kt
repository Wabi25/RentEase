package com.wabi25.rentease

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import com.wabi25.rentease.feature.auth.AuthRoute
import com.wabi25.rentease.feature.auth.PrivacyConsentRoute
import com.wabi25.rentease.feature.auth.TenantAccessPendingRoute
import com.wabi25.rentease.feature.billing.BillingRoute
import com.wabi25.rentease.feature.invoices.InvoicesRoute
import com.wabi25.rentease.feature.property.PropertyRoute
import com.wabi25.rentease.feature.property.PropertyAccessRoute
import com.wabi25.rentease.feature.tenant.TenantRoute
import com.wabi25.rentease.feature.tenant.TenantPortalRoute
import com.wabi25.rentease.feature.payments.PaymentsRoute

private const val AUTH_ROUTE = "auth"
private const val CONSENT_ROUTE = "privacy-consent"
private const val TENANT_ACCESS_PENDING_ROUTE = "tenant-access-pending"
private const val TENANT_PORTAL_ROUTE = "tenant-portal/{userId}/{propertyId}"
private const val PROPERTY_ROUTE = "properties/{userId}"
private const val PROPERTY_ACCESS_ROUTE = "property-access/{userId}/{propertyId}"
private const val TENANT_ROUTE = "tenants/{userId}/{propertyId}"
private const val BILLING_ROUTE = "billing/{userId}/{propertyId}/{tenancyId}"
private const val INVOICES_ROUTE = "invoices/{userId}/{propertyId}/{tenancyId}"

@Composable
fun RentEaseApp() {
    val viewModel: RentEaseViewModel = hiltViewModel()
    val authState by viewModel.state.collectAsStateWithLifecycle()
    val navController = rememberNavController()

    LaunchedEffect(authState) {
        when (val state = authState) {
            AppAuthenticationState.Loading -> Unit
            AppAuthenticationState.SignedOut -> navController.navigate(AUTH_ROUTE) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
            is AppAuthenticationState.SignedIn -> {
                val route = if (state.requiresConsent) {
                    CONSENT_ROUTE
                } else if (state.tenantAccessGranted && !state.tenantPropertyId.isNullOrBlank()) {
                    "tenant-portal/${state.user.id}/${state.tenantPropertyId}"
                } else if (state.tenantAccessPending) {
                    TENANT_ACCESS_PENDING_ROUTE
                } else if (state.accessRequestRejectionReason != null) {
                    TENANT_ACCESS_PENDING_ROUTE
                } else {
                    "properties/${state.user.id}"
                }
                navController.navigate(route) {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    RentEaseTheme {
        if (authState == AppAuthenticationState.Loading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            NavHost(
                navController = navController,
                startDestination = AUTH_ROUTE,
            ) {
                composable(AUTH_ROUTE) {
                    AuthRoute()
                }
                composable(CONSENT_ROUTE) {
                    val signedInState = authState as? AppAuthenticationState.SignedIn
                    if (signedInState != null) {
                        PrivacyConsentRoute(
                            user = signedInState.user,
                            onSignOut = viewModel::signOut,
                        )
                    }
                }
                composable(TENANT_ACCESS_PENDING_ROUTE) {
                    val signedInState = authState as? AppAuthenticationState.SignedIn
                    if (signedInState != null) {
                        TenantAccessPendingRoute(
                            user = signedInState.user,
                            rejectionReason = signedInState.accessRequestRejectionReason,
                            onRetryRequest = {
                                navController.navigate(CONSENT_ROUTE) {
                                    launchSingleTop = true
                                }
                            },
                            onSignOut = viewModel::signOut,
                        )
                    }
                }
                composable(
                    route = TENANT_PORTAL_ROUTE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                    ),
                ) { entry ->
                    TenantPortalRoute(
                        userId = requireNotNull(entry.arguments?.getString("userId")),
                        propertyId = requireNotNull(entry.arguments?.getString("propertyId")),
                        onSignOut = viewModel::signOut,
                    )
                }
                composable(
                    route = PROPERTY_ROUTE,
                    arguments = listOf(navArgument("userId") { type = NavType.StringType }),
                ) { entry ->
                    val userId = requireNotNull(entry.arguments?.getString("userId"))
                    PropertyRoute(
                        onSignOut = viewModel::signOut,
                        onManageTenants = { propertyId ->
                            navController.navigate("tenants/$userId/$propertyId")
                        },
                        onManageAccess = { propertyId ->
                            navController.navigate("property-access/$userId/$propertyId")
                        },
                        onReviewPayments = { propertyId ->
                            navController.navigate("payments/$userId/$propertyId")
                        },
                    )
                }
                composable(
                    route = PROPERTY_ACCESS_ROUTE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                    ),
                ) {
                    PropertyAccessRoute(onBack = { navController.popBackStack() })
                }
                composable(
                    route = TENANT_ROUTE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                    ),
                ) { entry ->
                    TenantRoute(
                        onBack = { navController.popBackStack() },
                        onOpenBilling = { tenancyId ->
                            val routeUserId = requireNotNull(entry.arguments?.getString("userId"))
                            val propertyId = requireNotNull(entry.arguments?.getString("propertyId"))
                            navController.navigate("billing/$routeUserId/$propertyId/$tenancyId")
                        },
                    )
                }
                composable(
                    route = BILLING_ROUTE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                        navArgument("tenancyId") { type = NavType.StringType },
                    ),
                ) { entry ->
                    val userId = requireNotNull(entry.arguments?.getString("userId"))
                    val propertyId = requireNotNull(entry.arguments?.getString("propertyId"))
                    val tenancyId = requireNotNull(entry.arguments?.getString("tenancyId"))
                    BillingRoute(
                        onBack = { navController.popBackStack() },
                        onOpenInvoices = {
                            navController.navigate("invoices/$userId/$propertyId/$tenancyId")
                        },
                    )
                }
                composable(
                    route = INVOICES_ROUTE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                        navArgument("tenancyId") { type = NavType.StringType },
                    ),
                ) {
                    InvoicesRoute(onBack = { navController.popBackStack() })
                }
                composable(
                    route = "payments/{userId}/{propertyId}",
                    arguments = listOf(
                        navArgument("userId") { type = NavType.StringType },
                        navArgument("propertyId") { type = NavType.StringType },
                    ),
                ) {
                    PaymentsRoute(onBack = { navController.popBackStack() })
                }
            }
        }
    }
}
