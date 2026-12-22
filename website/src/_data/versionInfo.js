const fs = require("fs");
const path = require("path");

const DEFAULT_REPOSITORY = "HamRadioOnline/kst4contest";
const REPOSITORY_PATTERN = /^[A-Za-z0-9-]+\/[A-Za-z0-9._-]+$/;
const FILE_NAME_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/;
const MAX_PACKAGE_BYTES_EXCLUSIVE = 1024 * 1024 * 1024;

// Read on every call so that the repository follows the environment
// (a fork builds its own feed) and tests can change it.
function repository() {
    const value =
        process.env.GITHUB_REPOSITORY || DEFAULT_REPOSITORY;

    if (!REPOSITORY_PATTERN.test(value)) {
        throw new Error(
            `GITHUB_REPOSITORY is not a valid repository: ${value}`
        );
    }

    return value;
}

const LABEL_MAP = { enhancement: "added", bug: "fixed" };

const GITHUB_API_ATTEMPTS = 3;

function wait(milliseconds) {
    return new Promise(
        (resolve) => setTimeout(resolve, milliseconds)
    );
}

async function githubGet(urlPath) {
    const headers = {
        Accept: "application/vnd.github+json"
    };

    if (process.env.GITHUB_TOKEN) {
        headers.Authorization =
            `Bearer ${process.env.GITHUB_TOKEN}`;
    }

    const apiBase =
        `https://api.github.com/repos/${repository()}`;

    let lastError = null;

    for (
        let attempt = 1;
        attempt <= GITHUB_API_ATTEMPTS;
        attempt++
    ) {
        try {
            const res = await fetch(
                `${apiBase}${urlPath}`,
                {
                    headers,
                    signal: AbortSignal.timeout(15000)
                }
            );

            if (res.ok) {
                return res.json();
            }

            const rateLimitRemaining =
                res.headers.get("x-ratelimit-remaining");

            const rateLimitReset =
                res.headers.get("x-ratelimit-reset");

            const rateLimitInfo =
                rateLimitRemaining === null
                    ? ""
                    : `, rate limit remaining `
                    + rateLimitRemaining
                    + (
                        rateLimitReset
                            ? `, reset ${rateLimitReset}`
                            : ""
                    );

            lastError = new Error(
                `GitHub API ${urlPath} failed with `
                + `HTTP ${res.status}${rateLimitInfo}`
            );

            // Authentication and permission errors do not
            // become valid by retrying.
            if (
                ![408, 429].includes(res.status)
                && res.status < 500
            ) {
                throw lastError;
            }
        } catch (err) {
            lastError = err;

            // Do not hide an invalid or expired token behind
            // repeated requests.
            if (
                /HTTP (401|403|404)/.test(err.message)
            ) {
                throw err;
            }
        }

        if (attempt < GITHUB_API_ATTEMPTS) {
            await wait(attempt * 500);
        }
    }

    throw lastError
    || new Error(`GitHub API ${urlPath} failed`);
}

// UpdateChecker.java parses <versionNumber> with Double.parseDouble() and
// compares it against ApplicationConstants.APPLICATION_CURRENTVERSIONNUMBER,
// which encodes patch releases by appending the patch digit(s) instead of a
// third dot (e.g. tag v1.41.1 -> app version 1.411, v1.41.0 -> 1.41). See
// commit 38ef50c ("...set to 1.41.1 for upcoming hotfix" -> 1.411).
function toAppVersionNumber(tag) {
    const cleaned = tag.replace(/^v/, "");
    const [major, minor, ...rest] = cleaned.split(".");
    if (rest.length === 0) return cleaned;
    const patch = rest.join("");
    return /^0*$/.test(patch) ? `${major}.${minor}` : `${major}.${minor}${patch}`;
}

function toSemanticVersion(tag) {
    return tag
        .replace(/^v/, "")
        .split("-")[0]
        .split("+")[0];
}

function escapeXml(value) {
    return String(value ?? "")
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;");
}

/**
 * Shortens a change list to at most limit characters without breaking a line apart:
 * it ends after the last complete line. Only when the first line alone is too long
 * is that line cut, between two words if possible, and marked with an ellipsis.
 */
function shortenChanges(text, limit) {
    if (text.length <= limit) {
        return text;
    }
    // One character more, so a line that ends exactly at the limit counts as complete.
    const lineEnd = text.slice(0, limit + 1).lastIndexOf("\n");
    const complete = lineEnd > 0 ? text.slice(0, lineEnd).trimEnd() : "";
    if (complete) {
        return complete;
    }
    const space = text.slice(0, limit).lastIndexOf(" ");
    const end = space > limit / 2 ? space : limit - 1;
    return `${text.slice(0, end).trimEnd()}\u2026`;
}

// Strips GitHub's auto-generated release-notes markdown noise (headings,
// "Full Changelog" links, PR author attributions) down to plain text.
function cleanReleaseBody(body) {
    const lines = [];
    for (let line of (body || "").split("\n")) {
        if (/^#{1,3}\s/.test(line)) continue;
        if (line.trim().startsWith("**Full Changelog**")) continue;
        line = line.replace(/\s+by @\S+ in https:\/\/\S+/, "");
        line = line.replace(/^\* /, "- ");
        if (line.trim()) lines.push(line);
    }
    return lines.join("\n").replace(/\n{3,}/g, "\n\n").trim();
}

// Groups closed issues (excluding PRs) in the (since, until] window by
// label into "added" (enhancement) / "fixed" (bug) bullet lists.
async function getIssuesForRelease(since, until) {
    const buckets = { added: [], fixed: [] };
    let page = 1;
    for (;;) {
        const items = await githubGet(`/issues?state=closed&per_page=100&page=${page}`);
        if (!items.length) break;
        for (const issue of items) {
            if (issue.pull_request) continue;
            const closed = issue.closed_at || "";
            if (!(closed > since && closed <= until)) continue;
            const labels = issue.labels.map((l) => l.name);
            const bucket = Object.keys(LABEL_MAP).find((l) => labels.includes(l));
            if (bucket) buckets[LABEL_MAP[bucket]].push(`- ${issue.title}`);
        }
        if (items.length < 100) break;
        page++;
    }
    return { added: buckets.added.join("\n"), fixed: buckets.fixed.join("\n") };
}

// version-history.xml holds hand-written <changeLog> entries for releases
// published before GitHub Releases existed; re-emitted verbatim here.
function loadHistoryEntries() {
    const historyPath = path.join(__dirname, "version-history.xml");
    const xml = fs.readFileSync(historyPath, "utf-8");
    return [...xml.matchAll(/<changeLog>[\s\S]*?<\/changeLog>/g)].map((m) => m[0]);
}

function historyEntryVersion(entryXml) {
    const m = entryXml.match(/<changedVersionNumber>([\s\S]*?)<\/changedVersionNumber>/);
    return m ? m[1].trim() : null;
}

// Static <roadmap>/<bugsReported> sections carried over from the previous
// hand-maintained XML on do5amf.funkerportal.de. UpdateChecker.java doesn't
// parse these, kept only so the migration doesn't drop existing content.
function loadLegacySections() {
    const legacyPath = path.join(__dirname, "version-legacy-sections.xml");
    const xml = fs.readFileSync(legacyPath, "utf-8");
    const roadmap = xml.match(/<roadmap>[\s\S]*?<\/roadmap>/);
    const bugsReported = xml.match(/<bugsReported>[\s\S]*?<\/bugsReported>/);
    return [roadmap ? roadmap[0] : null, bugsReported ? bugsReported[0] : null].filter(Boolean);
}

// Fixed asset name patterns of a release, see spec 1d. The first match
// wins; everything else (manuals, .flatpakref, SHA256SUMS.txt, *.sig, the
// feed itself) is not an update package.
const ASSET_PATTERNS = [
    [/^praktiKST-[A-Za-z0-9._-]+-windows-x64\.zip$/, "windows-zip", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-windows-x64\.msi$/, "windows-msi", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-linux-x86_64\.AppImage$/, "linux-appimage", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-debian-amd64\.deb$/, "linux-deb", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-fedora-x86_64\.rpm$/, "linux-rpm", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-archlinux-x86_64\.pkg\.tar\.zst$/, "linux-arch", "x86_64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-archlinux-(?:aarch64|arm64)\.pkg\.tar\.zst$/, "linux-arch", "arm64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-macos-arm64\.dmg$/, "macos-dmg", "arm64"],
    [/^KST4Contest-[A-Za-z0-9._-]+-macos-x86_64\.dmg$/, "macos-dmg", "x86_64"]
];

// Deterministic classifier: asset name -> {packageType, architecture},
// or null for files that are not update packages.
function classifyAsset(name) {
    if (typeof name !== "string") return null;
    for (const [pattern, packageType, architecture] of ASSET_PATTERNS) {
        if (pattern.test(name)) return { packageType, architecture };
    }
    return null;
}

// Builds the <updatePackages> block (spec 1d) from the release assets:
// only artefact data, never URLs, checksums or commands. Returns the XML
// lines, or "" when the release has no usable package. Throws on a
// malformed assets value; the caller decides to omit the block then.
function buildUpdatePackages(release) {
    const assets = release.assets;
    if (assets === undefined || assets === null) return "";
    if (!Array.isArray(assets)) {
        throw new Error("release assets is not a list");
    }

    const seen = new Set();
    const packages = [];

    for (const asset of [...assets].sort(
        (first, second) => String(first && first.name) < String(second && second.name) ? -1 : 1
    )) {
        const name = asset && asset.name;
        const kind = classifyAsset(name);
        if (!kind || !FILE_NAME_PATTERN.test(name)) continue;

        const size = asset.size;
        if (
            !Number.isInteger(size)
            || size <= 0
            || size >= MAX_PACKAGE_BYTES_EXCLUSIVE
        ) continue;

        // The client discards the whole block on a duplicate key.
        const key = `${kind.packageType}/${kind.architecture}`;
        if (seen.has(key)) continue;
        seen.add(key);

        packages.push({ ...kind, name, size });
    }

    if (packages.length === 0) return "";

    const lines = [
        `    <updatePackages formatVersion="1" semanticVersion="${escapeXml(toSemanticVersion(release.tagName))}">`
    ];
    for (const entry of packages) {
        lines.push(
            "        <updatePackage>",
            `            <packageType>${escapeXml(entry.packageType)}</packageType>`,
            `            <architecture>${escapeXml(entry.architecture)}</architecture>`,
            `            <fileName>${escapeXml(entry.name)}</fileName>`,
            `            <fileSizeBytes>${entry.size}</fileSizeBytes>`,
            "        </updatePackage>"
        );
    }
    lines.push("    </updatePackages>");
    return lines.join("\n");
}

// Builds kst4ContestVersionInfo.xml (the update-checker feed read by
// UpdateChecker.java) from GitHub releases + closed issues, falling back to
// version-history.xml for releases that predate GitHub Releases.
async function generateVersionInfo() {
    try {
        const historyEntries = loadHistoryEntries();

        const rawReleases =
            await githubGet("/releases?per_page=100");

        if (!Array.isArray(rawReleases)) {
            throw new Error(
                "GitHub releases response was not an array"
            );
        }

        const releases = rawReleases
            .map((release) => ({
                tagName: release.tag_name,
                publishedAt: release.published_at || "",
                name:
                    release.name
                    || release.tag_name,
                body: release.body || "",
                isPrerelease: release.prerelease,
                isDraft: release.draft,
                assets: release.assets
            }))
            .sort(
                (first, second) =>
                    first.publishedAt
                    < second.publishedAt
                        ? 1
                        : -1
            );

        const stableReleases = releases.filter(
            (release) =>
                !release.isPrerelease
                && !release.isDraft
        );

        const stable = stableReleases[0];

        if (
            !stable
            || !stable.tagName
            || !stable.publishedAt
        ) {
            throw new Error(
                "GitHub did not return "
                + "a published Stable release"
            );
        }

        const ghVersions = new Set(
            stableReleases.map(
                (release) =>
                    toAppVersionNumber(
                        release.tagName
                    )
            )
        );

        const parts = [];
        parts.push('<?xml version="1.0" encoding="UTF-8" standalone="no"?>');
        parts.push("<praktiKST>");

        const latestTag = stable ? stable.tagName : null;

        parts.push("    <latestVersion>");
        if (stable) {
            const latestIssues = await getIssuesForRelease(
                "1970-01-01T00:00:00Z",
                stable.publishedAt
            );

            // Kept for application versions that still expect the old numeric format.
            parts.push(
                `        <versionNumber>${escapeXml(toAppVersionNumber(latestTag))}</versionNumber>`
            );

            // Used by current application versions for correct semantic comparison
            // and display, for example 1.41.1 instead of 1.411.
            parts.push(
                `        <semanticVersion>${escapeXml(toSemanticVersion(latestTag))}</semanticVersion>`
            );

            parts.push("        <adminMessage></adminMessage>");
            parts.push(
                `        <majorChanges>${escapeXml(shortenChanges(latestIssues.added, 300))}</majorChanges>`
            );

            // The release page is deliberately platform-neutral. The application
            // cannot know whether the user needs Windows, Linux or macOS packages.
            parts.push(
                `        <latestVersionPathOnWebserver>https://github.com/${repository()}/releases/tag/${latestTag}</latestVersionPathOnWebserver>`
            );
        }
        parts.push("    </latestVersion>");

        // A failure here only drops the block; it must not abort the
        // build like the rest of the feed does (spec 1d).
        try {
            const packagesBlock = buildUpdatePackages(stable);
            if (packagesBlock) parts.push(packagesBlock);
        } catch (err) {
            console.warn(
                "[versionInfo] updatePackages omitted: " + err.message
            );
        }

        // UpdateChecker.parseUpdateXMLFile() never actually reads this field
        // (setNeedUpdateResourcesSinceLastVersion is never called); the
        // previous server always hardcoded "nothing" here, so we match that.
        parts.push("    <needUpdateSinceLastVersion>");
        parts.push("        <filename>nothing</filename>");
        parts.push("    </needUpdateSinceLastVersion>");

        for (const section of loadLegacySections()) {
            parts.push(section);
        }

        for (let i = 0; i < stableReleases.length; i++) {
            const rel = stableReleases[i];
            const until = rel.publishedAt;
            const since = stableReleases[i + 1] ? stableReleases[i + 1].publishedAt : "1970-01-01T00:00:00Z";
            const issues = await getIssuesForRelease(since, until);

            parts.push("    <changeLog>");

            parts.push(`        <changedVersionNumber>${escapeXml(toSemanticVersion(rel.tagName))}</changedVersionNumber>`);
            parts.push(`        <date>${escapeXml(until.slice(0, 10))}</date>`);
            parts.push(`        <description>${escapeXml(rel.name)}</description>`);
            parts.push(`        <added>${escapeXml(issues.added)}</added>`);
            parts.push(`        <changed>${escapeXml(cleanReleaseBody(rel.body))}</changed>`);
            parts.push(`        <fixed>${escapeXml(issues.fixed)}</fixed>`);
            parts.push("        <removed></removed>");
            parts.push("    </changeLog>");
        }

        for (const entry of historyEntries) {
            const version = historyEntryVersion(entry);
            if (version && ghVersions.has(version)) continue;
            parts.push(entry);
        }

        parts.push("</praktiKST>");
        return parts.join("\n");
    } catch (err) {
        throw new Error(
            "[versionInfo] Could not generate "
            + "a complete update feed. "
            + "The website build has been aborted "
            + "so that the existing production feed "
            + "remains untouched: "
            + err.message,
            { cause: err }
        );
    }
}

module.exports = generateVersionInfo;
module.exports.classifyAsset = classifyAsset;
module.exports.buildUpdatePackages = buildUpdatePackages;
module.exports.shortenChanges = shortenChanges;
