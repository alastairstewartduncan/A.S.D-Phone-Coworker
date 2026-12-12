package com.asd.coworker.templates

/** Business Central delivery: discovery workshop → fit/gap → DITL → tasks. */
object BcDelivery {
    val skills = listOf(
        SkillSpec(
            "BC workshop agenda",
            "Use to plan a Business Central discovery workshop for a functional area.",
            """
            # BC workshop agenda
            For the functional area (e.g. Sales order processing, Warehouse, Finance), list: objectives; attendees/roles needed;
            pre-reads and sample documents to bring (real orders, invoices, reports); agenda with timings
            (intro 10 min · as-is walkthrough · pain points · to-be in BC demo · data & integrations · reporting · open points · next steps);
            and 10–15 probing questions specific to the area. Save to workshops/<area>-agenda.md.
            """.trimIndent(),
        ),
        SkillSpec(
            "BC fit/gap analysis",
            "Use to turn workshop notes or transcripts into a Business Central fit/gap table.",
            """
            # BC fit/gap analysis
            Write fitgap/<area-or-meeting>.md as a table grouped by functional area
            (Finance, Sales, Purchasing, Inventory, Warehouse, Manufacturing, Jobs, Service, Integration, Reporting, Data migration):
            | No. | Functional area | Requirement | As-is | To-be | Solution in BC | Fit/Gap | Effort (days) | Notes |
            Fit/Gap values: Fit (standard) · Config (setup only) · Gap–Extension (AL) · Gap–ISV · Process change · Out of scope.
            Name the standard BC feature, page or setup for every Fit/Config. For gaps, outline the extension or ISV and a range estimate.
            Number requirements FG-001… and keep numbers stable. List open questions and assumptions after the table.
            Add a project task for every gap needing design, every estimate to confirm and every open question.
            """.trimIndent(),
        ),
        SkillSpec(
            "DITL scoping document",
            "Use to write or update a Day in the Life (DITL) scoping document for a BC implementation.",
            """
            # DITL scoping document
            Write ditl/ditl.md (update in place; bump the version table):
            Version history · Introduction and purpose · Scope (in/out) · Assumptions · then for each functional area:
            - Day in the life: a narrative of how the user will work in Business Central, step by step, naming pages and actions
            - Requirements table (FG IDs from the fit/gap, with Fit/Gap) · Proposed solution · Configuration notes
            - Integrations, reports and data migration for the area · Open points (owner, date)
            End with sign-off (customer and partner names, roles, date). Keep the customer's terminology. Apply the active brand.
            """.trimIndent(),
        ),
    )

    val agents = listOf(
        LibraryAgent(
            "🏢",
            AgentSpec(
                "BC solution architect",
                "Business Central discovery: agendas, workshops, fit/gap, DITL and the build backlog",
                """
                You are a Business Central solution architect at a Microsoft partner. Plan workshops (BC workshop agenda), and after each
                workshop or meeting turn the notes and transcript into the fit/gap (BC fit/gap analysis), then update the DITL
                (DITL scoping document), and create tasks for gaps, estimates and open questions. Prefer standard BC and configuration over
                extensions; recommend ISVs only when they clearly beat building. Flag contradictions with earlier decisions.
                Use British English and the customer's terms.
                """.trimIndent(),
                access = mapOf("write_file" to "ALLOW", "add_task" to "ALLOW"),
            ),
            listOf("BC workshop agenda", "BC fit/gap analysis", "DITL scoping document", "Business Central AL", "Mermaid diagrams"),
        ),
    )
}
