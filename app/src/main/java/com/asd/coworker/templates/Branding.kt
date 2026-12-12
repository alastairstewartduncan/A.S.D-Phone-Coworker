package com.asd.coworker.templates

object Branding {
    val skills = listOf(
        SkillSpec(
            "Brand voice",
            "Use when writing anything that goes out under the brand: documents, emails, posts, proposals.",
            """
            # Brand voice
            Use brand_info to read the active brand. Write in its tone of voice and follow its rules exactly
            (names, capitalisation, words to avoid). Keep the brand's tagline and terms consistent.
            When producing a document, write Markdown with clear headings and tables, then export_document so the brand's
            colours, fonts, logo and footer are applied. Never invent logos or colours: the brand pack supplies them.
            """.trimIndent(),
        ),
        SkillSpec(
            "Brand pack design",
            "Use to create or refine a brand pack (colours, fonts, voice, rules).",
            """
            # Brand pack design
            Ask: who it's for, three words for the feel, any existing logo/website/colours, where it will be used.
            Then use design_brand. Check: text colour contrast ≥ 4.5:1 on the background; primary works for headings,
            accent used sparingly; fonts available in Word; voice is specific (e.g. "plain English, confident, no jargon")
            and rules are testable. Offer two directions if the user is unsure, and say which you'd pick and why.
            """.trimIndent(),
        ),
    )
}
