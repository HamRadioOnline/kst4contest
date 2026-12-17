const fs = require("fs");
const path = require("path");
const markdownIt = require("markdown-it");
const markdownItAnchor = require("markdown-it-anchor");

const MANUAL_PAGE_ORDER = {
    de: [
        "home",
        "installation",
        "konfiguration",
        "contest-workflow",
        "log-synchronisation",
        "airscout-integration",
        "dx-cluster-server",
        "funktionen",
        "makros-und-variablen",
        "benutzeroberflaeche",
        "changelog"
    ],
    en: [
        "home",
        "installation",
        "configuration",
        "contest-workflow",
        "log-sync",
        "airscout-integration",
        "dx-cluster-server",
        "features",
        "macros-and-variables",
        "user-interface",
        "changelog"
    ]
};

// Removes HTML tags until none are left, so that nested input such as
// "<<b>script>" cannot reassemble a tag after a single pass.
function stripHtmlTags(value) {
    let previous;
    let current = value;

    do {
        previous = current;
        current = current.replace(/<[^>]+>/g, "");
    } while (current !== previous);

    return current;
}

function markdownToPlainText(value) {
    const withoutLinks = (value || "")
        .replace(/!\[([^\]]*)\]\([^)]+\)/g, "$1")
        .replace(/\[([^\]]+)\]\([^)]+\)/g, "$1");

    return stripHtmlTags(withoutLinks)
        .replace(/[*_~`]/g, "")
        .replace(/\s+/g, " ")
        .trim();
}

function extractManualTitle(raw, fallbackTitle) {
    const heading = (raw || "").match(/^#\s+(.+)$/m);
    return heading ? markdownToPlainText(heading[1]) : fallbackTitle;
}

function extractManualSummary(raw) {
    const blocks = (raw || "").split(/\r?\n\s*\r?\n/);

    for (const block of blocks) {
        const trimmed = block.trim();

        if (!trimmed
            || /^(#|>|\||---|```|!\[)/.test(trimmed)
            || /^[-*+]\s/.test(trimmed)
            || /^\d+[.)]\s/.test(trimmed)) {
            continue;
        }

        return markdownToPlainText(trimmed);
    }

    return "";
}

function getManualPageOrder(lang, slug) {
    const configuredOrder = MANUAL_PAGE_ORDER[lang] || [];
    const index = configuredOrder.indexOf(slug);

    return index >= 0 ? index : 999;
}

function selectLatestNews(newsItems) {
    return [...(newsItems || [])]
        .sort((first, second) => second.date - first.date)
        .slice(0, 1);
}

function githubCompatibleSlug(value) {
    return (value || "")
        .trim()
        .toLowerCase()
        .replace(/[^\p{L}\p{N}\s_-]/gu, "")
        .replace(/\s+/g, "-");
}

function rewriteManualLinks(content, lang) {
    return (content || "")

        // Manual images are stored next to the Markdown sources in github_docs.
        // The website publishes them from one shared, language-neutral directory.
        // Pandoc-only attribute blocks such as "{ width=85% }" are stripped for HTML output.
        .replace(
            /!\[([^\]]*)\]\((?!https?:\/\/|\/)([^)\s]+\.(?:png|jpe?g|gif|svg|webp))\)(?:\s*\{[^}]+\})?/gi,
            (match, altText, imagePath) => {
                const fileName = path.posix.basename(
                    imagePath.replace(/\\/g, "/")
                );

                return `![${altText}](/manual/assets/${fileName})`;
            }
        )

        // GitHub-Wiki-Links im Stil [[de-Installation]] oder [[en-Installation]]
        .replace(/\[\[(en|de)-([^\]|]+)\]\]/g, (match, linkLang, slug) => {
            return `[${slug.replace(/-/g, " ")}](/manual/${linkLang}/${slug.toLowerCase()}/)`;
        })

        // GitHub-Wiki-Links mit Label: [[Text|de-Installation]]
        .replace(/\[\[([^\]|]+)\|(en|de)-([^\]]+)\]\]/g, (match, label, linkLang, slug) => {
            return `[${label}](/manual/${linkLang}/${slug.toLowerCase()}/)`;
        })

        // Markdown links to German or English manual pages.
        // The source may contain an optional ".md" suffix and an optional anchor.
        // Both forms must be converted to the corresponding website manual URL.
        .replace(
            /\]\((en|de)-([^#)]+?)(?:\.md)?(?:#([^)]+))?\)/g,
            (match, linkLang, slug, anchor) => {
                const fragment = anchor ? `#${anchor}` : "";

                return `](/manual/${linkLang}/${slug.toLowerCase()}/${fragment})`;
            }
        );
}

function extractInlinePlainText(inlineToken) {
    if (!inlineToken) {
        return "";
    }

    if (Array.isArray(inlineToken.children) && inlineToken.children.length > 0) {
        return inlineToken.children
            .map((child) => {
                if (child.type === "text" || child.type === "code_inline") {
                    return child.content;
                }
                if (child.type === "softbreak" || child.type === "hardbreak") {
                    return " ";
                }
                return "";
            })
            .join("")
            .replace(/\s+/g, " ")
            .trim();
    }

    return (inlineToken.content || "").replace(/\s+/g, " ").trim();
}

function configureResponsiveTables(mdLib) {
    mdLib.core.ruler.push("table_data_labels", (state) => {
        const tableStack = [];

        for (let i = 0; i < state.tokens.length; i++) {
            const token = state.tokens[i];

            if (token.type === "table_open") {
                tableStack.push({ headers: [], inHead: false, colIndex: 0 });
            } else if (token.type === "table_close") {
                tableStack.pop();
            } else if (tableStack.length > 0) {
                const current = tableStack[tableStack.length - 1];

                if (token.type === "thead_open") {
                    current.inHead = true;
                } else if (token.type === "thead_close") {
                    current.inHead = false;
                } else if (token.type === "th_open" && current.inHead) {
                    const nextToken = state.tokens[i + 1];
                    current.headers.push(
                        nextToken && nextToken.type === "inline"
                            ? extractInlinePlainText(nextToken)
                            : ""
                    );
                } else if (token.type === "tr_open" && !current.inHead) {
                    current.colIndex = 0;
                } else if (token.type === "td_open" && !current.inHead) {
                    const label = current.headers[current.colIndex];
                    if (label) {
                        token.attrSet("data-label", label);
                    }
                    current.colIndex += 1;
                }
            }
        }
    });

    const defaultTableOpen = mdLib.renderer.rules.table_open ||
        ((tokens, idx, options, env, self) => self.renderToken(tokens, idx, options));
    const defaultTableClose = mdLib.renderer.rules.table_close ||
        ((tokens, idx, options, env, self) => self.renderToken(tokens, idx, options));

    mdLib.renderer.rules.table_open = (tokens, idx, options, env, self) => {
        return `<div class="table-scroll">${defaultTableOpen(tokens, idx, options, env, self)}`;
    };

    mdLib.renderer.rules.table_close = (tokens, idx, options, env, self) => {
        return `${defaultTableClose(tokens, idx, options, env, self)}</div>`;
    };
}

function configureResponsiveFigures(mdLib) {
    const escapeHtml = mdLib.utils.escapeHtml;

    mdLib.core.ruler.push("standalone_image_figures", (state) => {
        const tokens = state.tokens;

        for (let i = 0; i < tokens.length - 2; i++) {
            if (
                tokens[i].type === "paragraph_open" &&
                tokens[i + 1].type === "inline" &&
                tokens[i + 2].type === "paragraph_close"
            ) {
                const children = (tokens[i + 1].children || []).filter(
                    (child) =>
                        child.type !== "softbreak" &&
                        child.type !== "hardbreak" &&
                        !(child.type === "text" && child.content.trim() === "")
                );

                if (
                    children.length > 0 &&
                    children.every((child) => child.type === "image")
                ) {
                    const figureTokens = children.map((imgToken) => {
                        const src = imgToken.attrGet("src") || "";
                        const alt = extractInlinePlainText(imgToken);
                        const safeSrc = escapeHtml(src);
                        const safeAlt = escapeHtml(alt);
                        const caption = safeAlt
                            ? `<figcaption class="manual-figure-caption">${safeAlt}</figcaption>`
                            : "";
                        const htmlToken = new state.Token("html_block", "", 0);
                        htmlToken.content =
                            `<figure class="manual-figure">` +
                            `<a class="manual-figure-link" href="${safeSrc}" target="_blank" rel="noopener" aria-label="${safeAlt ? `Open full-size image: ${safeAlt}` : "Open full-size image"}">` +
                            `<img src="${safeSrc}" alt="${safeAlt}" loading="lazy" decoding="async">` +
                            `</a>` +
                            `${caption}</figure>\n`;
                        return htmlToken;
                    });

                    tokens.splice(i, 3, ...figureTokens);
                    i += figureTokens.length - 1;
                }
            }
        }
    });
}

module.exports = function (eleventyConfig) {

    eleventyConfig.addFilter("dateToIso", function (dateObj) {
        return new Date(dateObj).toISOString().split("T")[0];
    });

    eleventyConfig.addFilter("dateToRfc822", function (dateObj) {
        return new Date(dateObj).toUTCString();
    });

    eleventyConfig.addFilter("readableDate", function (dateObj) {
        return new Intl.DateTimeFormat("en", {
            year: "numeric",
            month: "long",
            day: "numeric"
        }).format(dateObj);
    });

    eleventyConfig.addCollection("sortedFeatures", function (collectionApi) {
        return collectionApi.getFilteredByTag("features").sort((a, b) => {
            return (a.data.order || 999) - (b.data.order || 999);
        });
    });

    eleventyConfig.addCollection("featuredFeatures", function (collectionApi) {
        return collectionApi.getFilteredByTag("features")
            .filter(item => item.data.featured)
            .sort((a, b) => {
                return (a.data.order || 999) - (b.data.order || 999);
            });
    });

    eleventyConfig.addCollection("latestNews", function (collectionApi) {
        return selectLatestNews(
            collectionApi.getFilteredByTag("news")
        );
    });

    eleventyConfig.addFilter("whereTag", function(collection, tag) {
        return collection.filter(item => item.data.tags && item.data.tags.includes(tag));
    });

    eleventyConfig.addPassthroughCopy({ "src/assets": "assets" });

    eleventyConfig.addPassthroughCopy({
        "../github_docs/*.{png,jpg,jpeg,gif,svg,webp}": "manual/assets"
    });

    const md = markdownIt({
        html: true,
        linkify: true,
        typographer: true
    }).use(markdownItAnchor, {
        slugify: githubCompatibleSlug,
        permalink: markdownItAnchor.permalink.headerLink()
    });
    configureResponsiveTables(md);
    configureResponsiveFigures(md);

    eleventyConfig.amendLibrary("md", (mdLib) => {
        configureResponsiveTables(mdLib);
        configureResponsiveFigures(mdLib);
    });

    eleventyConfig.addFilter("markdown", function (value) {
        return md.render(value || "");
    });

    eleventyConfig.addCollection("manualPages", function () {
        const docsDir = path.join(__dirname, "..", "github_docs");

        if (!fs.existsSync(docsDir)) {
            return [];
        }

        return fs.readdirSync(docsDir)
            .filter(file => /^(en|de)-.+\.md$/.test(file))
            .map(file => {
                const fullPath = path.join(docsDir, file);
                const raw = fs.readFileSync(fullPath, "utf8");

                const lang = file.startsWith("de-") ? "de" : "en";
                const slug = file
                    .replace(/^en-/, "")
                    .replace(/^de-/, "")
                    .replace(/\.md$/, "")
                    .toLowerCase();

                const fallbackTitle = file
                    .replace(/^en-/, "")
                    .replace(/^de-/, "")
                    .replace(/\.md$/, "")
                    .replace(/-/g, " ");

                const title = extractManualTitle(raw, fallbackTitle);

                return {
                    file,
                    lang,
                    slug,
                    title,
                    summary: extractManualSummary(raw),
                    order: getManualPageOrder(lang, slug),
                    content: rewriteManualLinks(raw, lang)
                };
            })
            .sort((a, b) => {
                return a.lang.localeCompare(b.lang)
                    || a.order - b.order
                    || a.title.localeCompare(b.title);
            });
    });

    return {
        dir: {
            input: "src",
            output: "_site",
            includes: "_includes",
            layouts: "_layouts"
        },
        markdownTemplateEngine: "njk",
        htmlTemplateEngine: "njk"
    };
};

module.exports.selectLatestNews = selectLatestNews;
module.exports.configureResponsiveTables = configureResponsiveTables;
module.exports.configureResponsiveFigures = configureResponsiveFigures;
