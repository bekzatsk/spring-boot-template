package kz.innlab.starter.autoconfigure

import kz.innlab.starter.shared.security.FreshLoginGuard
import kz.innlab.starter.config.AuthSecurityProperties
import kz.innlab.starter.config.AuthTokenProperties
import kz.innlab.starter.user.controller.AdminRoleController
import kz.innlab.starter.user.controller.AdminUserController
import kz.innlab.starter.user.controller.UserController
import kz.innlab.starter.user.repository.AdminAuditLogRepository
import kz.innlab.starter.user.repository.RoleDefinitionRepository
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.AdminUserService
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.RefreshTokenRevoker
import kz.innlab.starter.user.service.RoleService
import kz.innlab.starter.user.service.UserProvisioningService
import kz.innlab.starter.user.service.UserService
import kz.innlab.starter.user.service.PropertyRegistrationPolicy
import kz.innlab.starter.user.service.RegistrationPolicy
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.shared.password.PasswordPolicy
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.crypto.password.PasswordEncoder

/** User profile and admin user management. */
@Configuration(proxyBeanMethods = false)
class UserAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun userService(
        userRepository: UserRepository,
        userProvisioningService: UserProvisioningService,
        adminUserService: AdminUserService
    ): UserService = UserService(userRepository, userProvisioningService, adminUserService)

    /** Find-or-create of the sign-in providers and self sign-up; the providers in `authentication` call it. */
    @Bean
    @ConditionalOnMissingBean
    fun userProvisioningService(
        userRepository: UserRepository,
        registrationPolicy: RegistrationPolicy,
        refreshTokenRevoker: RefreshTokenRevoker,
        deviceRegistrationRevoker: DeviceRegistrationRevoker,
        domainEvents: DomainEvents
    ): UserProvisioningService = UserProvisioningService(
        userRepository, registrationPolicy, refreshTokenRevoker, deviceRegistrationRevoker, domainEvents
    )

    /** `app.auth.registration.enabled`; declare a [RegistrationPolicy] for invite-only or allow-list sign-up. */
    @Bean
    @ConditionalOnMissingBean
    fun registrationPolicy(authTokenProperties: AuthTokenProperties): RegistrationPolicy =
        PropertyRegistrationPolicy(authTokenProperties)

    @Bean
    @ConditionalOnMissingBean
    fun adminUserService(
        userRepository: UserRepository,
        passwordEncoder: PasswordEncoder,
        refreshTokenRevoker: RefreshTokenRevoker,
        auditLogRepository: AdminAuditLogRepository,
        freshLoginGuard: FreshLoginGuard,
        roleService: RoleService,
        domainEvents: DomainEvents,
        passwordPolicy: PasswordPolicy
    ): AdminUserService = AdminUserService(
        userRepository, passwordEncoder, refreshTokenRevoker, auditLogRepository, freshLoginGuard,
        roleService, domainEvents, passwordPolicy
    )

    @Bean
    @ConditionalOnMissingBean
    fun roleService(
        roleDefinitionRepository: RoleDefinitionRepository,
        userRepository: UserRepository,
        auditLogRepository: AdminAuditLogRepository
    ): RoleService = RoleService(roleDefinitionRepository, userRepository, auditLogRepository)

    @Bean
    @ConditionalOnMissingBean
    fun adminRoleController(roleService: RoleService): AdminRoleController = AdminRoleController(roleService)

    @Bean
    @ConditionalOnMissingBean
    fun freshLoginGuard(authSecurityProperties: AuthSecurityProperties): FreshLoginGuard =
        FreshLoginGuard(authSecurityProperties)

    @Bean
    @ConditionalOnMissingBean
    fun userController(userService: UserService): UserController = UserController(userService)

    @Bean
    @ConditionalOnMissingBean
    fun adminUserController(adminUserService: AdminUserService): AdminUserController =
        AdminUserController(adminUserService)
}
