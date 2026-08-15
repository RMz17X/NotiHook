package com.hijitoko.notihook.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_configs")
data class AppConfigEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val enabled: Boolean = false,
    val forwardEnabled: Boolean = false,
    val apiUrl: String = "",
    val httpMethod: String = HttpMethod.POST,
    val payloadType: String = PayloadType.FORM,
    val additionalValuesJson: String = "{}",
    @ColumnInfo(defaultValue = DEFAULT_EXPECTED_RESPONSE)
    val expectedResponse: String = DEFAULT_EXPECTED_RESPONSE
) {
    companion object {
        /** Expected response used when validating a forward; a custom value by default. */
        const val DEFAULT_EXPECTED_RESPONSE = "DONE"

        /** Forward is successful only when the API returns HTTP 200. */
        const val MODE_HTTP_200 = "200"

        /** Forward is successful only when the response body reports status "success". */
        const val MODE_STATUS_SUCCESS = "SUCCESS"
    }
}

object HttpMethod {
    const val GET = "GET"
    const val POST = "POST"
}

object PayloadType {
    const val FORM = "FORM"
    const val JSON = "JSON"
}
