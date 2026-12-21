@file:Suppress("PropertyName")
package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val codec = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }

@Serializable data class TokenDto(val access_token: String, val refresh_token: String = "", val expires_in: Long)
@Serializable data class DriveDto(val default_drive_id: String, val name: String = "", val avatar: String = "",
    val resource_drive_id: String = "", val backup_drive_id: String = "")
@Serializable data class SpaceDto(val personal_space_info: SpaceDetail = SpaceDetail())
@Serializable data class SpaceDetail(val used_size: Long = 0, val total_size: Long = 0)
@Serializable data class PartDto(val part_number: Int, val upload_url: String = "")
@Serializable data class FileDto(val file_id: String, val parent_file_id: String = "", val name: String = "",
    val type: String = "", val size: Long = 0, val upload_id: String = "",
    val part_info_list: List<PartDto> = emptyList(), val exist: Boolean = false, val rapid_upload: Boolean = false,
    val created_at: String = "", val updated_at: String = "") {
    fun file() = CloudFile(file_id, parent_file_id, name, type == "folder", size,
        driveTime(created_at), driveTime(updated_at))
}
@Serializable data class PageDto(val items: List<FileDto> = emptyList(), val next_marker: String = "")

@Serializable data class ResultDto(val results: List<TitleDto> = emptyList())
@Serializable data class GenreDto(val id: Int)
@Serializable data class TitleDto(val id: Int, val title: String = "", val name: String = "",
    val original_title: String = "", val original_name: String = "", val poster_path: String = "",
    val release_date: String = "", val first_air_date: String = "", val genre_ids: List<Int> = emptyList(),
    val genres: List<GenreDto> = emptyList(), val overview: String = "") {
    fun show(tv: Boolean) = Show(id, name.ifBlank { title }, original_name.ifBlank { original_title },
        first_air_date.ifBlank { release_date }.take(4).toIntOrNull(), tv, poster_path,
        16 in genre_ids || genres.any { it.id == 16 }, overview)
}
@Serializable data class GroupsDto(val results: List<GroupDto> = emptyList())
@Serializable data class GroupDto(val id: String, val name: String)
@Serializable data class OrderDto(val groups: List<SeasonDto>)
@Serializable data class SeasonDto(val order: Int = 0, val episodes: List<EpisodeDto> = emptyList())
@Serializable data class EpisodeDto(val season_number: Int, val episode_number: Int, val name: String = "", val order: Int = 0) {
    fun episode() = Episode(season_number, episode_number, name)
}
