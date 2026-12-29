package com.saschl.cameragps.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import cameragps.sharednew.generated.resources.Res
import cameragps.sharednew.generated.resources.faq_background_work_answer
import cameragps.sharednew.generated.resources.faq_background_work_question
import cameragps.sharednew.generated.resources.faq_camera_not_appearing_answer
import cameragps.sharednew.generated.resources.faq_camera_not_appearing_question
import cameragps.sharednew.generated.resources.faq_camera_not_connecting_answer
import cameragps.sharednew.generated.resources.faq_camera_not_connecting_question
import cameragps.sharednew.generated.resources.faq_connect_camera_answer
import cameragps.sharednew.generated.resources.faq_connect_camera_question
import cameragps.sharednew.generated.resources.faq_disconnects_answer
import cameragps.sharednew.generated.resources.faq_disconnects_question
import cameragps.sharednew.generated.resources.faq_enable_service_answer
import cameragps.sharednew.generated.resources.faq_enable_service_question
import cameragps.sharednew.generated.resources.faq_gps_accuracy_answer
import cameragps.sharednew.generated.resources.faq_gps_accuracy_question
import cameragps.sharednew.generated.resources.faq_permissions_answer
import cameragps.sharednew.generated.resources.faq_permissions_question
import cameragps.sharednew.generated.resources.guide_intro
import cameragps.sharednew.generated.resources.guide_title
import cameragps.sharednew.generated.resources.help_about_description
import cameragps.sharednew.generated.resources.help_about_title
import cameragps.sharednew.generated.resources.help_close_description
import cameragps.sharednew.generated.resources.help_faq_title
import cameragps.sharednew.generated.resources.help_need_more_description
import cameragps.sharednew.generated.resources.help_need_more_title
import cameragps.sharednew.generated.resources.how_about_privacy
import cameragps.sharednew.generated.resources.how_about_privacy_answer
import cameragps.sharednew.generated.resources.is_there_documenation
import cameragps.sharednew.generated.resources.is_there_documenation_answer
import cameragps.sharednew.generated.resources.report_copied
import cameragps.sharednew.generated.resources.report_copy
import cameragps.sharednew.generated.resources.report_error
import cameragps.sharednew.generated.resources.report_preparing
import com.sasch.cameragps.sharednew.diagnostics.TroubleshootingReporter
import com.sasch.cameragps.sharednew.ui.components.ScreenContent
import com.sasch.cameragps.sharednew.ui.components.ScrollbarLazyColumn
import com.saschl.cameragps.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber

private data class FaqItem(
    val questionRes: StringResource,
    val answerRes: StringResource,
    val containsLink: Boolean = false,
    @StringRes val overrideAnswerRes: Int? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(
    onBackClick: () -> Unit,
    reporter: TroubleshootingReporter,
    onTroubleshootingClick: () -> Unit = {}
) {
    val uriHandler = LocalUriHandler.current
    fun openUrl(url: String) {
        runCatching { uriHandler.openUri(url) }
            .onFailure { Timber.w(it, "Failed to open URL: %s", url) }
    }

    val faqItems = listOf(
        FaqItem(
            questionRes = Res.string.is_there_documenation,
            answerRes = Res.string.is_there_documenation_answer,
            containsLink = true
        ),
        FaqItem(
            questionRes = Res.string.how_about_privacy,
            answerRes = Res.string.how_about_privacy_answer,
            overrideAnswerRes = R.string.help_privacy_answer_fork
        ),
        FaqItem(
            questionRes = Res.string.faq_enable_service_question,
            answerRes = Res.string.faq_enable_service_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_connect_camera_question,
            answerRes = Res.string.faq_connect_camera_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_camera_not_appearing_question,
            answerRes = Res.string.faq_camera_not_appearing_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_camera_not_connecting_question,
            answerRes = Res.string.faq_camera_not_connecting_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_permissions_question,
            answerRes = Res.string.faq_permissions_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_gps_accuracy_question,
            answerRes = Res.string.faq_gps_accuracy_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_background_work_question,
            answerRes = Res.string.faq_background_work_answer
        ),
        FaqItem(
            questionRes = Res.string.faq_disconnects_question,
            answerRes = Res.string.faq_disconnects_answer
        )
    )

    ScreenContent {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(Res.string.help_faq_title),
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBackClick) {
                            Icon(
                                painterResource(R.drawable.arrow_back_24px),
                                contentDescription = stringResource(Res.string.help_close_description)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    )
                )
            }
        ) { innerPadding ->
            ScrollbarLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 16.dp, horizontal = 16.dp)
            ) {
                // App description
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(Res.string.help_about_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(Res.string.help_about_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.2f)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.help_support_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { openUrl(ORIGINAL_AUTHOR_SUPPORT_URL) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f)
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                ) {
                                    Text(
                                        text = androidx.compose.ui.res.stringResource(
                                            R.string.help_support_original_author
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { openUrl(FORK_DEVELOPER_SUPPORT_URL) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f)
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                ) {
                                    Text(
                                        text = androidx.compose.ui.res.stringResource(
                                            R.string.help_support_fork_developer
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Entry point to the visual troubleshooting guide
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTroubleshootingClick() },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(Res.string.guide_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(Res.string.guide_intro),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }

                item {
                    ForkBugReportCard(
                        reporter = reporter,
                        onReportBugClick = { openUrl(FORK_ISSUES_URL) }
                    )
                }

                // FAQ items
                items(faqItems) { faq ->
                    var expanded by remember { mutableStateOf(faq == faqItems.first()) }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded = !expanded },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(faq.questionRes),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (expanded) {
                                Spacer(modifier = Modifier.height(8.dp))
                                if (faq.containsLink) {
                                    val linkStyles = TextLinkStyles(
                                        style = SpanStyle(
                                            color = MaterialTheme.colorScheme.primary,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    )
                                    val forkIntro = androidx.compose.ui.res.stringResource(
                                        R.string.help_docs_fork_intro
                                    )
                                    val forkRepoLabel = androidx.compose.ui.res.stringResource(
                                        R.string.help_docs_fork_repo_label
                                    )
                                    val originalRepoLabel = androidx.compose.ui.res.stringResource(
                                        R.string.help_docs_original_repo_label
                                    )
                                    Text(
                                        text = buildAnnotatedString {
                                            append(forkIntro)
                                            append("\n\n")
                                            append(forkRepoLabel)
                                            append("\n")
                                            withLink(
                                                LinkAnnotation.Url(
                                                    url = FORK_REPO_URL,
                                                    styles = linkStyles,
                                                    linkInteractionListener = { openUrl(FORK_REPO_URL) }
                                                )
                                            ) {
                                                append(FORK_REPO_URL)
                                            }
                                            append("\n\n")
                                            append(originalRepoLabel)
                                            append("\n")
                                            withLink(
                                                LinkAnnotation.Url(
                                                    url = ORIGINAL_REPO_URL,
                                                    styles = linkStyles,
                                                    linkInteractionListener = { openUrl(ORIGINAL_REPO_URL) }
                                                )
                                            ) {
                                                append(ORIGINAL_REPO_URL)
                                            }
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text(
                                        text = faq.overrideAnswerRes?.let {
                                            androidx.compose.ui.res.stringResource(it)
                                        } ?: stringResource(faq.answerRes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(Res.string.help_need_more_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(Res.string.help_need_more_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForkBugReportCard(
    reporter: TroubleshootingReporter,
    onReportBugClick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember(reporter) { mutableStateOf(false) }
    var failed by remember(reporter) { mutableStateOf(false) }
    var copied by remember(reporter) { mutableStateOf(false) }

    fun copySummary() {
        if (busy) return
        busy = true
        failed = false
        copied = false
        scope.launch {
            try {
                reporter.copySummary()
                copied = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = androidx.compose.ui.res.stringResource(R.string.help_bug_report_description),
                style = MaterialTheme.typography.bodySmall
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onReportBugClick) {
                    Text(androidx.compose.ui.res.stringResource(R.string.help_bug_report_github_button))
                }
                OutlinedButton(onClick = { copySummary() }, enabled = !busy) {
                    Text(stringResource(Res.string.report_copy))
                }
            }
            when {
                busy -> Text(stringResource(Res.string.report_preparing))
                failed -> Text(
                    stringResource(Res.string.report_error),
                    color = MaterialTheme.colorScheme.error
                )

                copied -> Text(stringResource(Res.string.report_copied))
            }
        }
    }
}

private const val ORIGINAL_AUTHOR_SUPPORT_URL = "https://buymeacoffee.com/wj8tism4dq"
private const val FORK_DEVELOPER_SUPPORT_URL = "https://ko-fi.com/dongdongdev"
private const val FORK_REPO_URL = "https://github.com/yo1918/alpha-gps"
private const val FORK_ISSUES_URL = "https://github.com/yo1918/alpha-gps/issues"
private const val ORIGINAL_REPO_URL = "https://github.com/Saschl/alpha-gps"

