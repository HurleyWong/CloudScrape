package com.cloudscrape.app.ui

import org.junit.Assert.*
import org.junit.Test

class MarkdownTextTest {
    @Test fun stripsRedundantVersionTitleButKeepsSubtitle() {
        val simple = """
            ## CloudScrape v1.9.4

            - **彻底修复 TMDB API 密钥丢失**：使用 `Vault.shared`
              - 子项说明
        """.trimIndent()
        val blocks = parseMarkdownBlocks(simple, stripTitleVersion = "1.9.4")
        assertEquals(2, blocks.size)
        assertEquals(MarkdownBlock.BulletItem(0, "**彻底修复 TMDB API 密钥丢失**：使用 `Vault.shared`"), blocks[0])
        assertEquals(MarkdownBlock.BulletItem(1, "子项说明"), blocks[1])

        val withSubtitle = """
            ## CloudScrape v1.8.1 · Filmix 体验升级

            ### 重点修复
            - 修复签名校验
        """.trimIndent()
        val subBlocks = parseMarkdownBlocks(withSubtitle, stripTitleVersion = "1.8.1")
        assertEquals(3, subBlocks.size)
        assertEquals(MarkdownBlock.Heading(2, "CloudScrape v1.8.1 · Filmix 体验升级"), subBlocks[0])
        assertEquals(MarkdownBlock.Heading(3, "重点修复"), subBlocks[1])
        assertEquals(MarkdownBlock.BulletItem(0, "修复签名校验"), subBlocks[2])
    }

    @Test fun parsesAllCommonReleaseNoteBlockTypes() {
        val md = """
            ### 核心更新

            1. 第一项优化
            2. 第二项优化

            > 提示：所有安装包均会校验 SHA-256

            | 指标 | 旧版 | 新版 |
            | --- | --- | --- |
            | 速度 | `80 KB/s` | **`1.2 MB/s`** |

            ```
            ./gradlew :app:assembleRelease
            ```

            ---

            完整说明见下方链接。
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        assertEquals(8, blocks.size)
        assertEquals(MarkdownBlock.Heading(3, "核心更新"), blocks[0])
        assertEquals(MarkdownBlock.OrderedItem(0, "1", "第一项优化"), blocks[1])
        assertEquals(MarkdownBlock.OrderedItem(0, "2", "第二项优化"), blocks[2])
        assertEquals(MarkdownBlock.BlockQuote("提示：所有安装包均会校验 SHA-256"), blocks[3])
        assertEquals(
            MarkdownBlock.Table(
                headers = listOf("指标", "旧版", "新版"),
                rows = listOf(listOf("速度", "`80 KB/s`", "**`1.2 MB/s`**")),
            ),
            blocks[4]
        )
        assertEquals(MarkdownBlock.CodeBlock("", "./gradlew :app:assembleRelease"), blocks[5])
        assertEquals(MarkdownBlock.Divider, blocks[6])
        assertEquals(MarkdownBlock.Paragraph("完整说明见下方链接。"), blocks[7])
    }

    @Test fun parsesNestedInlineCodeInsideBoldAndGuardsUnderscores() {
        val nodes = parseInlineMarkdown("安装包 **`57.42 MiB`（60.21 MB）** 与 `ic_launcher_background` 和 ic_launcher_round")
        assertEquals(
            listOf(
                InlineNode.Text("安装包 "),
                InlineNode.Bold(
                    listOf(
                        InlineNode.Code("57.42 MiB"),
                        InlineNode.Text("（60.21 MB）"),
                    )
                ),
                InlineNode.Text(" 与 "),
                InlineNode.Code("ic_launcher_background"),
                InlineNode.Text(" 和 ic_launcher_round"),
            ),
            nodes
        )
    }

    @Test fun parsesLinksStrikeItalicAndRejectsUnsafeSchemes() {
        val nodes = parseInlineMarkdown(
            "查看 [**GitHub**](https://github.com/HurleyWong/CloudScrape)、~~旧方案~~、*强调* 与 [unsafe](javascript:alert(1))"
        )
        assertEquals(
            listOf(
                InlineNode.Text("查看 "),
                InlineNode.Link(listOf(InlineNode.Bold(listOf(InlineNode.Text("GitHub")))), "https://github.com/HurleyWong/CloudScrape"),
                InlineNode.Text("、"),
                InlineNode.Strike(listOf(InlineNode.Text("旧方案"))),
                InlineNode.Text("、"),
                InlineNode.Italic(listOf(InlineNode.Text("强调"))),
                InlineNode.Text(" 与 [unsafe](javascript:alert(1))"),
            ),
            nodes
        )
    }

    @Test fun handlesUnclosedMarkersAndEscapesGracefully() {
        val nodes = parseInlineMarkdown("""保留 \*星号\* 与未闭合 **粗体 和 `代码""")
        assertEquals(
            listOf(InlineNode.Text("保留 *星号* 与未闭合 **粗体 和 `代码")),
            nodes
        )
    }
}
