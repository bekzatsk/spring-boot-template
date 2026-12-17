package kz.innlab.starter.user.model

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

/** Stores a [Role] as its name in `user_roles.role`, where the enum used to put it. */
@Converter
class RoleConverter : AttributeConverter<Role, String> {

    override fun convertToDatabaseColumn(attribute: Role?): String? = attribute?.name

    override fun convertToEntityAttribute(dbData: String?): Role? = dbData?.let(Role::of)
}
