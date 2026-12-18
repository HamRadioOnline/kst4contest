const fs = require("fs");
const path = require("path");

const DEFAULT_FILE = path.join(
    __dirname,
    "..",
    "_site",
    "kst4ContestVersionInfo.xml"
);

function fail(message) {
    throw new Error(`[versionInfo validation] ${message}`);
}

function normaliseVersion(value) {
    return String(value || "")
        .trim()
        .replace(/^v/, "")
        .split("-")[0]
        .split("+")[0];
}

const DEFAULT_REPOSITORY = "HamRadioOnline/kst4contest";
const REPOSITORY_PATTERN = /^[A-Za-z0-9-]+\/[A-Za-z0-9._-]+$/;
const FILE_NAME_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/;
const MAX_PACKAGE_BYTES_EXCLUSIVE = 1024 * 1024 * 1024;

const PACKAGE_TYPES = new Set([
    "windows-zip",
    "windows-msi",
    "macos-dmg",
    "linux-appimage",
    "flatpak",
    "linux-deb",
    "linux-rpm",
    "linux-arch"
]);

// The seven direct children of <changeLog>, in the order the old
// clients read them.
const CHANGELOG_CHILDREN = [
    "changedVersionNumber",
    "date",
    "description",
    "added",
    "changed",
    "fixed",
    "removed"
];

// Same source as versionInfo.js, so that both agree on the repository.
function repository() {
    const value =
        process.env.GITHUB_REPOSITORY || DEFAULT_REPOSITORY;

    if (!REPOSITORY_PATTERN.test(value)) {
        fail(`GITHUB_REPOSITORY is not a valid repository: ${value}`);
    }

    return value;
}

// Reads the first element of that name, with or without attributes.
function extractTag(xml, tagName) {
    const match = xml.match(
        new RegExp(
            `<${tagName}(?:\\s[^<>]*)?>([\\s\\S]*?)<\\/${tagName}>`
        )
    );

    return match ? match[1].trim() : null;
}

function extractAttribute(xml, tagName, attribute) {
    const tag = xml.match(
        new RegExp(`<${tagName}(\\s[^<>]*)?>`)
    );
    const value = tag && tag[1]
        ? tag[1].match(
            new RegExp(`\\s${attribute}\\s*=\\s*"([^"]*)"`)
        )
        : null;

    return value ? value[1] : null;
}

// Names of the direct child elements of a flat entry whose children only
// carry text.
function childNames(entryXml) {
    return [
        ...entryXml.matchAll(
            /<([A-Za-z_][\w:.-]*)(?:\s[^<>]*)?(?:\/>|>[\s\S]*?<\/\1>)/g
        )
    ].map((match) => match[1]);
}

function validateUpdatePackages(xml, semanticVersion) {
    const block = xml.match(
        /<updatePackages(?:\s[^<>]*)?>[\s\S]*?<\/updatePackages>/
    );

    if (!block) {
        return 0;
    }

    if (extractAttribute(block[0], "updatePackages", "formatVersion") !== "1") {
        fail("<updatePackages> formatVersion is not 1");
    }

    if (
        extractAttribute(block[0], "updatePackages", "semanticVersion")
        !== semanticVersion
    ) {
        fail(
            "<updatePackages> semanticVersion does not match "
            + "<latestVersion>"
        );
    }

    const entries = [
        ...block[0].matchAll(
            /<updatePackage>([\s\S]*?)<\/updatePackage>/g
        )
    ].map((match) => match[1]);

    const seen = new Set();

    for (const entry of entries) {
        const packageType = extractTag(entry, "packageType");
        const architecture = extractTag(entry, "architecture");
        const fileName = extractTag(entry, "fileName");
        const size = extractTag(entry, "fileSizeBytes");

        if (!PACKAGE_TYPES.has(packageType)) {
            fail(`unknown packageType: ${packageType}`);
        }

        if (!architecture) {
            fail("an <updatePackage> has no architecture");
        }

        if (!fileName || !FILE_NAME_PATTERN.test(fileName)) {
            fail(`invalid fileName: ${fileName}`);
        }

        if (
            !/^[0-9]+$/.test(size || "")
            || Number(size) <= 0
            || Number(size) >= MAX_PACKAGE_BYTES_EXCLUSIVE
        ) {
            fail(`invalid fileSizeBytes: ${size}`);
        }

        const key = `${packageType}/${architecture}`;

        if (seen.has(key)) {
            fail(`duplicate update package ${key}`);
        }

        seen.add(key);
    }

    return entries.length;
}

// Applies the removal until nothing changes, so that nested input such as
// "<!-<!---->-->" cannot leave a fresh comment behind after a single pass.
function removeUntilStable(value, pattern) {
    let previous;
    let current = value;

    do {
        previous = current;
        current = current.replace(pattern, "");
    } while (current !== previous);

    return current;
}

function assertWellFormedStructure(xml) {
    if (/&(?!amp;|lt;|gt;|quot;|apos;|#\d+;|#x[0-9a-f]+;)/i.test(xml)) {
        fail("the XML contains an unescaped ampersand");
    }

    const withoutCommentsAndDeclaration = removeUntilStable(
        xml,
        /<!--[\s\S]*?-->|<\?[\s\S]*?\?>/g
    );

    const tagPattern =
        /<\/?([A-Za-z_][\w:.-]*)(?:\s[^<>]*?)?\s*\/?>/g;

    const stack = [];
    let match;

    while (
        (match = tagPattern.exec(withoutCommentsAndDeclaration)) !== null
        ) {
        const fullTag = match[0];
        const tagName = match[1];

        if (fullTag.startsWith("</")) {
            const openTag = stack.pop();

            if (openTag !== tagName) {
                fail(
                    `closing tag </${tagName}> does not match `
                    + `<${openTag || "none"}>`
                );
            }
        } else if (!fullTag.endsWith("/>")) {
            stack.push(tagName);
        }
    }

    if (stack.length > 0) {
        fail(`unclosed tag <${stack[stack.length - 1]}>`);
    }

    const remainingMarkup =
        withoutCommentsAndDeclaration.replace(tagPattern, "");

    // A plain ">" is legal character data and occurs in historical
    // changelog notation such as "->". A remaining "<" cannot be legal
    // after all valid tags have been removed.
    if (/</.test(remainingMarkup)) {
        fail("the XML contains malformed markup");
    }
}

function assertContainsTag(block, tagName) {
    const pattern =
        new RegExp(
            `<${tagName}(?:\\s[^<>]*)?>[\\s\\S]*?<\\/${tagName}>`
        );

    if (!pattern.test(block)) {
        fail(`required element <${tagName}> is missing`);
    }
}

function validateVersionInfo(xml, expectedStableVersion = "") {
    if (!xml || Buffer.byteLength(xml, "utf8") < 500) {
        fail("the generated file is empty or implausibly small");
    }

    assertWellFormedStructure(xml);

    const completeDocumentPattern =
        /^<\?xml[^>]*>\s*<praktiKST>[\s\S]*<\/praktiKST>\s*$/;

    if (!completeDocumentPattern.test(xml)) {
        fail(
            "the document does not contain one complete "
            + "<praktiKST> root element"
        );
    }

    const latestVersionBlock = extractTag(xml, "latestVersion");

    if (latestVersionBlock === null) {
        fail("<latestVersion> is missing");
    }

    for (const tagName of [
        "versionNumber",
        "semanticVersion",
        "adminMessage",
        "majorChanges",
        "latestVersionPathOnWebserver"
    ]) {
        assertContainsTag(latestVersionBlock, tagName);
    }

    const legacyVersion =
        extractTag(latestVersionBlock, "versionNumber");

    const semanticVersion =
        extractTag(latestVersionBlock, "semanticVersion");

    const releaseUrl =
        extractTag(
            latestVersionBlock,
            "latestVersionPathOnWebserver"
        );

    if (
        !legacyVersion
        || !/^\d+(?:\.\d+)?$/.test(legacyVersion)
    ) {
        fail(
            "<versionNumber> is not a valid legacy numeric version"
        );
    }

    if (
        !semanticVersion
        || !/^\d+\.\d+(?:\.\d+)?$/.test(semanticVersion)
    ) {
        fail("<semanticVersion> is not a valid Stable version");
    }

    // Feeds published before the move to the HamRadioOnline
    // organisation still carry the old repository owner. That exception
    // only applies to the official repository.
    const repo = repository();
    const releaseUrlPrefixes = [
        `https://github.com/${repo}/releases/tag/`
    ];

    if (repo === DEFAULT_REPOSITORY) {
        releaseUrlPrefixes.push(
            "https://github.com/praktimarc/"
            + "kst4contest/releases/tag/"
        );
    }
    if (
        !releaseUrl
        || !releaseUrlPrefixes.some(
            (prefix) => releaseUrl.startsWith(prefix)
        )
    ) {
        fail(
            "<latestVersionPathOnWebserver> is not "
            + "a KST4Contest release URL"
        );
    }

    const changeLogs = [
        ...xml.matchAll(
            /<changeLog>([\s\S]*?)<\/changeLog>/g
        )
    ].map((match) => match[1]);

    if (changeLogs.length === 0) {
        fail(
            "the document does not contain any "
            + "<changeLog> entries"
        );
    }

    for (const entry of changeLogs) {
        for (const tagName of CHANGELOG_CHILDREN) {
            assertContainsTag(entry, tagName);
        }

        if (
            childNames(entry).join(",")
            !== CHANGELOG_CHILDREN.join(",")
        ) {
            fail(
                "a <changeLog> must have exactly the seven children "
                + CHANGELOG_CHILDREN.join(", ")
                + " in this order"
            );
        }
    }

    for (const match of xml.matchAll(/<bug>([\s\S]*?)<\/bug>/g)) {
        if (childNames(match[1]).length > 3) {
            fail("a <bug> entry has more than three children");
        }
    }

    const updatePackageCount =
        validateUpdatePackages(xml, semanticVersion);

    const expected = normaliseVersion(expectedStableVersion);

    if (expected) {
        if (semanticVersion !== expected) {
            fail(
                `latest Stable version ${semanticVersion} `
                + `does not match expected release ${expected}`
            );
        }

        const releaseEntryExists = changeLogs.some(
            (entry) =>
                extractTag(
                    entry,
                    "changedVersionNumber"
                ) === expected
        );

        if (!releaseEntryExists) {
            fail(
                "the changelog does not contain the expected "
                + `Stable release ${expected}`
            );
        }
    }

    return {
        semanticVersion,
        changeLogEntries: changeLogs.length,
        updatePackages: updatePackageCount
    };
}

function parseArguments(argv) {
    const result = {
        file: DEFAULT_FILE,
        expectedStableVersion:
            process.env.EXPECTED_STABLE_VERSION || ""
    };

    for (let index = 0; index < argv.length; index++) {
        if (
            argv[index] === "--file"
            && argv[index + 1]
        ) {
            result.file = path.resolve(argv[++index]);
        } else if (
            argv[index] === "--expected-stable"
            && argv[index + 1]
        ) {
            result.expectedStableVersion = argv[++index];
        } else {
            fail(
                `unknown or incomplete argument: ${argv[index]}`
            );
        }
    }

    return result;
}

if (require.main === module) {
    try {
        const options =
            parseArguments(process.argv.slice(2));

        const xml =
            fs.readFileSync(options.file, "utf8");

        const result =
            validateVersionInfo(
                xml,
                options.expectedStableVersion
            );

        console.log(
            `[versionInfo validation] OK: `
            + `Stable ${result.semanticVersion}, `
            + `${result.changeLogEntries} changelog entries, `
            + `${result.updatePackages} update packages, `
            + options.file
        );
    } catch (err) {
        console.error(err.message);
        process.exitCode = 1;
    }
}

module.exports = {
    normaliseVersion,
    validateVersionInfo
};