package com.jarvis.core.loop

import com.jarvis.core.config.Language

/** Everything the loop says out loud, in the selected language (spec 6.1.5, 8.5.4). */
class LoopMessages(private val language: Language) {
    private val fa get() = language == Language.PERSIAN

    fun done(summary: String?): String = summary?.takeIf { it.isNotBlank() } ?: if (fa) "انجام شد." else "Done."

    fun needsUser(question: String): String = question

    fun otpWait(message: String): String =
        if (fa) "به کد یکبار مصرف رسیدم. منتظرم خودتان کد را وارد کنید. $message" else "I've reached the one-time code. I'm waiting for you to enter it yourself. $message"

    fun paymentWait(message: String): String =
        if (fa) "به تأیید پرداخت رسیدم. منتظرم خودتان پرداخت را تأیید کنید. $message" else "I've reached the payment confirmation. I'm waiting for you to confirm it yourself. $message"

    fun handOver(message: String): String =
        if (fa) "این صفحه را باید خودتان انجام دهید، متوقف می‌شوم و منتظر می‌مانم. $message" else "This screen needs you, so I'm stopping and waiting. $message"

    fun maxSteps(progress: String): String =
        if (fa) "به سقف ۲۵ مرحله رسیدم و متوقف شدم. آخرین وضعیت: $progress" else "I used all 25 steps and stopped. Here's where I got to: $progress"

    fun failed(reason: String): String =
        if (fa) "نتوانستم کار را تمام کنم. دلیل: $reason" else "I couldn't finish the task. Reason: $reason"

    fun cancelled(progress: String): String =
        if (fa) "باشه، متوقف شدم. $progress" else "Okay, stopped. $progress"

    fun brainUnreachable(detail: String): String =
        if (fa) "به هوش مصنوعی دسترسی ندارم، پس متوقف می‌شوم. $detail" else "I can't reach the AI, so I'm stopping. $detail"

    fun secureScreen(): String =
        if (fa) "این صفحه محافظت‌شده است و تصویرش سیاه است؛ از متن رابط کاربری کار می‌کنم." else "This screen is protected and captures as black, so I'm working from the interface text."

    fun finishRejected(): String =
        "finish rejected: an error dialog is visible on screen; the goal is not verifiably met"

    fun stepProgress(step: Int, action: String?, ok: Boolean?): String = when {
        action == null -> if (fa) "هنوز اقدامی انجام نشده." else "No action was taken yet."
        fa -> "مرحله $step، آخرین اقدام $action" + (if (ok == false) " ناموفق بود." else ".")
        else -> "Step $step, last action $action" + (if (ok == false) " failed." else ".")
    }

    fun confirmDestructive(what: String): String =
        if (fa) "این کار برگشت‌ناپذیر است: $what. انجامش بدهم؟" else "This can't be undone: $what. Should I go ahead?"

    fun declined(): String = if (fa) "انجامش نمی‌دهم." else "Okay, I won't do that."
}
