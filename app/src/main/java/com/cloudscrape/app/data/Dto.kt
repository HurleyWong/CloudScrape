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
@Serializable data class GenreDto(val id: Int, val name: String = "")
private val genreLabels = mapOf(
    12 to "冒险", 14 to "奇幻", 16 to "动画", 18 to "剧情", 27 to "恐怖", 28 to "动作",
    35 to "喜剧", 36 to "历史", 37 to "西部", 53 to "惊悚", 80 to "犯罪", 99 to "纪录",
    878 to "科幻", 9648 to "悬疑", 10402 to "音乐", 10749 to "爱情", 10751 to "家庭",
    10752 to "战争", 10759 to "动作冒险", 10762 to "儿童", 10763 to "新闻", 10764 to "真人秀",
    10765 to "科幻奇幻", 10766 to "肥皂剧", 10767 to "脱口秀", 10768 to "战争政治"
)
@Serializable data class TitleDto(val id: Int, val title: String = "", val name: String = "",
    val original_title: String = "", val original_name: String = "", val poster_path: String = "",
    val backdrop_path: String = "", val vote_average: Double = 0.0, val tagline: String = "",
    val release_date: String = "", val first_air_date: String = "", val genre_ids: List<Int> = emptyList(),
    val genres: List<GenreDto> = emptyList(), val overview: String = "") {
    fun show(tv: Boolean): Show {
        val date = first_air_date.ifBlank { release_date }
        val names = genres.mapNotNull { it.name.ifBlank { genreLabels[it.id] } }
            .ifEmpty { genre_ids.mapNotNull { genreLabels[it] } }
            .distinct()
        return Show(id, name.ifBlank { title }, original_name.ifBlank { original_title },
            date.take(4).toIntOrNull(), tv, poster_path,
            16 in genre_ids || genres.any { it.id == 16 }, overview,
            backdrop_path, vote_average, names, tagline, date)
    }
}
@Serializable data class GroupsDto(val results: List<GroupDto> = emptyList())
@Serializable data class GroupDto(val id: String, val name: String)
@Serializable data class OrderDto(val groups: List<SeasonDto>)
@Serializable data class SeasonDto(val order: Int = 0, val episodes: List<EpisodeDto> = emptyList())
@Serializable data class EpisodeDto(val season_number: Int, val episode_number: Int, val name: String = "",
    val order: Int = 0, val overview: String = "", val air_date: String = "",
    val still_path: String = "", val vote_average: Double = 0.0) {
    fun episode() = Episode(season_number, episode_number, name, overview, air_date, still_path, vote_average)
}
