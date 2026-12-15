package io.github.retar.portfolio.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.styleModifier
import com.varabyte.kobweb.compose.ui.toAttrs
import com.varabyte.kobweb.core.Page
import com.varabyte.kobweb.core.layout.Layout
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.silk.style.toModifier
import io.github.retar.portfolio.LocalSetActiveSection
import io.github.retar.portfolio.components.PortfolioSectionId
import io.github.retar.portfolio.components.widgets.ArticleRow
import io.github.retar.portfolio.components.widgets.rise
import io.github.retar.portfolio.resources.LinkRes
import io.github.retar.portfolio.resources.NotesRes
import io.github.retar.portfolio.resources.StringRes
import io.github.retar.portfolio.seo.Seo
import io.github.retar.portfolio.styles.DisplayStyle
import io.github.retar.portfolio.styles.H1Text
import io.github.retar.portfolio.styles.SectionLabelStyle
import io.github.retar.portfolio.styles.SubtitleStyle
import io.github.retar.portfolio.styles.eyebrowText
import org.jetbrains.compose.web.dom.Div

/** Every engineering note, newest first. The home page shows only the latest few and links here. */
@Page
@Layout(".components.layouts.PageLayout")
@Composable
fun BlogPage() {
    val setActive = LocalSetActiveSection.current
    LaunchedEffect(Unit) { setActive(PortfolioSectionId.Blog) }

    Seo(
        title = "Engineering notes · Rok Retar",
        description = "Write-ups of problems Rok Retar solved in Kotlin, Kotlin Multiplatform and Kobweb, with the code.",
        path = LinkRes.Internal.Notes,
    )

    Div(attrs = Modifier.styleModifier { property("width", "100%") }.toAttrs()) {
        Div(
            attrs = Modifier.styleModifier {
                property("display", "flex")
                property("flex-direction", "column")
                property("gap", "1.5rem")
                property("padding-block", "clamp(2.5rem, 7vw, 6rem) clamp(1.5rem, 4vw, 3rem)")
            }.toAttrs(),
        ) {
            SpanText(text = StringRes.NotesEyebrow.value.eyebrowText(), modifier = SectionLabelStyle.toModifier().rise(0))
            H1Text(text = StringRes.NotesTitle.value, modifier = DisplayStyle.toModifier().rise(1))
            SpanText(
                text = StringRes.NotesSubtitle.value,
                modifier = SubtitleStyle.toModifier().rise(2).styleModifier { property("max-width", "58ch") },
            )
        }
        Div(attrs = Modifier.styleModifier { property("padding-bottom", "clamp(3rem, 7vw, 5rem)") }.toAttrs()) {
            NotesRes.all.forEach { note ->
                ArticleRow(
                    title = note.title.value,
                    description = note.description.value,
                    route = note.route,
                    image = note.image,
                    readLabel = StringRes.CtaReadNote.value,
                    titleIsH2 = true,
                )
            }
        }
    }
}
