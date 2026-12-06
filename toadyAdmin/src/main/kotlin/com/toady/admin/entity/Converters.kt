package com.toady.admin.entity

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

/**
 * 'Y'/'N' 문자 컬럼(USE_YN·DELETE_YN·LOCK_YN 등)을 Kotlin Boolean으로 바꾼다. 'Y'만 true이고 나머지는 false다.
 * QueryDSL 조건에서도 eq(true)처럼 쓰면 DB에는 'Y'로 넘어간다.
 */
@Converter
class YnConverter : AttributeConverter<Boolean, String> {
    override fun convertToDatabaseColumn(attribute: Boolean?): String = if (attribute == true) "Y" else "N"

    override fun convertToEntityAttribute(dbData: String?): Boolean = dbData == "Y"
}
