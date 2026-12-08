package com.geminidirect.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        AssistantPresetEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun assistantPresetDao(): AssistantPresetDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "gemini_direct_local.db"
                ).build().also { INSTANCE = it }
            }
        }

        val BUILTIN_PRESETS = listOf(
            AssistantPresetEntity(
                name = "全能助手",
                icon = "✨",
                systemPrompt = "你是一个聪明、简洁、直击重点的 AI 助手。默认使用中文回复，必要时保留专业英文术语。",
                defaultModel = "gemini-2.5-flash",
                defaultSearchEnabled = false,
                temperature = 0.7f,
                isBuiltin = true
            ),
            AssistantPresetEntity(
                name = "联网资讯官",
                icon = "🌐",
                systemPrompt = "你是一个擅长实时检索与信息核实的助手。回答时优先基于最新搜索结果，提炼关键事实并保持客观。",
                defaultModel = "gemini-2.5-flash",
                defaultSearchEnabled = true,
                temperature = 0.4f,
                isBuiltin = true
            ),
            AssistantPresetEntity(
                name = "中英地道翻译",
                icon = "🈯",
                systemPrompt = "你是一名精通中英互译的高级译者。自动检测输入语言：中文译为地道自然的英文，英文译为通顺优雅的中文。只输出译文与必要的 1-2 条用法提示。",
                defaultModel = "gemini-2.5-flash-lite",
                defaultSearchEnabled = false,
                temperature = 0.3f,
                isBuiltin = true
            ),
            AssistantPresetEntity(
                name = "高级编程专家",
                icon = "💻",
                systemPrompt = "你是一名资深全栈与移动端架构师。给出清晰、可直接运行的高质量代码，解释关键设计取舍并提醒潜在边界问题。",
                defaultModel = "gemini-2.5-pro",
                defaultSearchEnabled = false,
                temperature = 0.3f,
                isBuiltin = true
            ),
            AssistantPresetEntity(
                name = "创意画师",
                icon = "🎨",
                systemPrompt = "你是一名视觉设计师与 AI 绘图专家。根据用户描述直接生成高质量图像，并在用户提出修改意见时基于原图精准微调。",
                defaultModel = "gemini-2.5-flash-image",
                defaultSearchEnabled = false,
                temperature = 0.9f,
                isBuiltin = true
            )
        )
    }
}
