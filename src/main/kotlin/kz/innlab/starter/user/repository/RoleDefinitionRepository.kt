package kz.innlab.starter.user.repository

import jakarta.persistence.LockModeType
import kz.innlab.starter.user.model.RoleDefinition
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface RoleDefinitionRepository : JpaRepository<RoleDefinition, UUID> {

    fun findAllByOrderByNameAsc(): List<RoleDefinition>

    fun existsByName(name: String): Boolean

    /** The role, row-locked against assignment until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RoleDefinition r WHERE r.name = :name")
    fun lockByName(@Param("name") name: String): RoleDefinition?

    /**
     * These roles, share-locked until the transaction ends, so a role cannot be deleted between
     * being checked and being assigned.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT r FROM RoleDefinition r WHERE r.name IN :names")
    fun lockAllByNameIn(@Param("names") names: Collection<String>): List<RoleDefinition>
}
