const assert = require("node:assert/strict");
const test = require("node:test");

const generateVersionInfo =
    require("../src/_data/versionInfo");

const {
    validateVersionInfo
} = require("../scripts/validate-version-info");

const VALID_XML =
    `<?xml version="1.0" encoding="UTF-8" standalone="no"?>
<praktiKST>
    <latestVersion>
        <versionNumber>1.411</versionNumber>
        <semanticVersion>1.41.1</semanticVersion>
        <adminMessage></adminMessage>
        <majorChanges>Hotfix</majorChanges>
        <latestVersionPathOnWebserver>https://github.com/HamRadioOnline/kst4contest/releases/tag/v1.41.1</latestVersionPathOnWebserver>
    </latestVersion>
    <needUpdateSinceLastVersion>
        <filename>nothing</filename>
    </needUpdateSinceLastVersion>
    <changeLog>
        <changedVersionNumber>1.41.1</changedVersionNumber>
        <date>2026-07-08</date>
        <description>Hotfix</description>
        <added></added>
        <changed></changed>
        <fixed>Text input handling</fixed>
        <removed></removed>
    </changeLog>
</praktiKST>`;

test("accepts a complete update feed", () => {
    const result =
        validateVersionInfo(VALID_XML, "v1.41.1");

    assert.equal(result.semanticVersion, "1.41.1");
    assert.equal(result.changeLogEntries, 1);
});

test(
    "accepts a feed published before the move "
    + "to the HamRadioOnline organisation",
    () => {
        const legacyXml = VALID_XML.replace(
            "github.com/HamRadioOnline/",
            "github.com/praktimarc/"
        );

        const result =
            validateVersionInfo(legacyXml, "v1.41.1");

        assert.equal(result.semanticVersion, "1.41.1");
    }
);

test("rejects the former empty fallback", () => {
    assert.throws(
        () =>
            validateVersionInfo(
                '<?xml version="1.0" '
                + 'encoding="UTF-8"?>'
                + "<praktiKST></praktiKST>"
            ),
        /empty or implausibly small/
    );
});

test(
    "rejects a feed which does not contain "
    + "the expected Stable release",
    () => {
        assert.throws(
            () =>
                validateVersionInfo(
                    VALID_XML,
                    "v1.42.0"
                ),
            /does not match expected release/
        );
    }
);

test(
    "aborts generation when GitHub rejects "
    + "the API request",
    async () => {
        const originalFetch = global.fetch;

        global.fetch = async () => ({
            ok: false,
            status: 401,
            headers: {
                get: () => null
            }
        });

        try {
            await assert.rejects(
                generateVersionInfo(),
                /website build has been aborted.*HTTP 401/i
            );
        } finally {
            global.fetch = originalFetch;
        }
    }
);
// ---------------------------------------------------------------
// Update packages block (#61, spec 1d)
// ---------------------------------------------------------------

const {
    classifyAsset,
    buildUpdatePackages
} = generateVersionInfo;

test("classifies every release asset name pattern", () => {
    const cases = {
        "praktiKST-v1.50.0-windows-x64.zip":
            ["windows-zip", "x86_64"],
        "KST4Contest-v1.50.0-windows-x64.msi":
            ["windows-msi", "x86_64"],
        "KST4Contest-v1.50.0-linux-x86_64.AppImage":
            ["linux-appimage", "x86_64"],
        "KST4Contest-v1.50.0-debian-amd64.deb":
            ["linux-deb", "x86_64"],
        "KST4Contest-v1.50.0-fedora-x86_64.rpm":
            ["linux-rpm", "x86_64"],
        "KST4Contest-v1.50.0-archlinux-x86_64.pkg.tar.zst":
            ["linux-arch", "x86_64"],
        "KST4Contest-v1.50.0-archlinux-aarch64.pkg.tar.zst":
            ["linux-arch", "arm64"],
        "KST4Contest-v1.50.0-macos-arm64.dmg":
            ["macos-dmg", "arm64"],
        "KST4Contest-v1.50.0-macos-x86_64.dmg":
            ["macos-dmg", "x86_64"]
    };

    for (const [name, [packageType, architecture]]
        of Object.entries(cases)) {
        assert.deepEqual(
            classifyAsset(name),
            { packageType, architecture },
            name
        );
    }
});

test("skips manuals, flatpakref, checksums, signatures and the feed", () => {
    for (const name of [
        "KST4Contest-v1.50.0-manual-de.pdf",
        "KST4Contest-v1.50.0-manual-en.pdf",
        "de.x08.KST4Contest.flatpakref",
        "SHA256SUMS.txt",
        "SHA256SUMS.txt.sig",
        "KST4Contest-v1.50.0-windows-x64.msi.sig",
        "kst4ContestVersionInfo.xml",
        "kst4ContestVersionInfo.xml.sig",
        "KST4Contest-v1.50.0-macos-ppc.dmg",
        "../KST4Contest-v1.50.0-macos-arm64.dmg",
        ""
    ]) {
        assert.equal(classifyAsset(name), null, name);
    }
    assert.equal(classifyAsset(undefined), null);
});

const MSI = "KST4Contest-v1.50.0-windows-x64.msi";
const DMG = "KST4Contest-v1.50.0-macos-arm64.dmg";

test("builds the updatePackages block from release assets", () => {
    const block = buildUpdatePackages({
        tagName: "v1.50.0",
        assets: [
            { name: DMG, size: 151000000 },
            { name: "SHA256SUMS.txt", size: 400 },
            { name: MSI, size: 142335488 }
        ]
    });

    assert.match(
        block,
        /^ {4}<updatePackages formatVersion="1" semanticVersion="1\.50\.0">/
    );
    assert.match(block, /<fileName>KST4Contest-v1\.50\.0-windows-x64\.msi<\/fileName>/);
    assert.match(block, /<fileSizeBytes>142335488<\/fileSizeBytes>/);
    assert.match(block, /<packageType>macos-dmg<\/packageType>/);
    assert.doesNotMatch(block, /SHA256SUMS/);
    assert.match(block, /<\/updatePackages>$/);
});

test("builds no block without usable assets", () => {
    assert.equal(
        buildUpdatePackages({ tagName: "v1.50.0", assets: [] }),
        ""
    );
    assert.equal(
        buildUpdatePackages({ tagName: "v1.50.0" }),
        ""
    );
    assert.equal(
        buildUpdatePackages({
            tagName: "v1.50.0",
            assets: [
                { name: MSI, size: 0 },
                { name: DMG, size: 2 * 1024 ** 3 },
                { name: "KST4Contest-v1.50.0-macos-x86_64.dmg", size: "x" }
            ]
        }),
        ""
    );
});

test("keeps one package per type and architecture", () => {
    const block = buildUpdatePackages({
        tagName: "v1.50.0",
        assets: [
            { name: "KST4Contest-v1.50.0-archlinux-x86_64.pkg.tar.zst", size: 5 },
            { name: "KST4Contest-v1.50.0-debian-amd64.deb", size: 6 },
            { name: "KST4Contest-v1.50.0-archlinux-x86_64.pkg.tar.zst", size: 7 }
        ]
    });

    assert.equal(block.match(/<updatePackage>/g).length, 2);
});

function release(overrides = {}) {
    return {
        tag_name: "v1.50.0",
        published_at: "2026-12-01T00:00:00Z",
        name: "v1.50.0",
        body: "",
        prerelease: false,
        draft: false,
        assets: [
            { name: MSI, size: 142335488 },
            { name: DMG, size: 151000000 }
        ],
        ...overrides
    };
}

async function withGithub(releases, run) {
    const originalFetch = global.fetch;
    const urls = [];

    global.fetch = async (url) => {
        urls.push(String(url));
        const body = String(url).includes("/releases?")
            ? releases
            : [];
        return {
            ok: true,
            status: 200,
            headers: { get: () => null },
            json: async () => body
        };
    };

    try {
        return await run(urls);
    } finally {
        global.fetch = originalFetch;
    }
}

test("the generated feed carries a matching updatePackages block", async () => {
    const xml = await withGithub([release()], generateVersionInfo);

    assert.match(
        xml,
        /<\/latestVersion>\n {4}<updatePackages formatVersion="1" semanticVersion="1\.50\.0">/
    );
    assert.equal(
        xml.match(/<semanticVersion>(.*?)<\/semanticVersion>/)[1],
        "1.50.0"
    );
    assert.equal(
        validateVersionInfo(xml, "v1.50.0").semanticVersion,
        "1.50.0"
    );
});

test("a release without assets gives a valid feed without a block", async () => {
    const xml = await withGithub(
        [release({ assets: [] })],
        generateVersionInfo
    );

    assert.doesNotMatch(xml, /<updatePackages/);
    assert.equal(
        validateVersionInfo(xml, "v1.50.0").semanticVersion,
        "1.50.0"
    );
});

test("an error in the packages section leaves the feed without a block", async () => {
    const xml = await withGithub(
        [release({ assets: "not-a-list" })],
        generateVersionInfo
    );

    assert.doesNotMatch(xml, /<updatePackages/);
    assert.equal(
        validateVersionInfo(xml, "v1.50.0").semanticVersion,
        "1.50.0"
    );
});

test("reads the repository from GITHUB_REPOSITORY", async () => {
    const original = process.env.GITHUB_REPOSITORY;
    process.env.GITHUB_REPOSITORY = "Example-Org/kst4.fork";

    try {
        let requested;
        const xml = await withGithub([release()], async (urls) => {
            const result = await generateVersionInfo();
            requested = urls;
            return result;
        });

        assert.ok(
            requested.every((url) => url.includes("/repos/Example-Org/kst4.fork/"))
        );
        assert.match(
            xml,
            /github\.com\/Example-Org\/kst4\.fork\/releases\/tag\/v1\.50\.0/
        );
        assert.equal(
            validateVersionInfo(xml, "v1.50.0").semanticVersion,
            "1.50.0"
        );
        // A feed of another repository is rejected by the default.
        delete process.env.GITHUB_REPOSITORY;
        assert.throws(
            () => validateVersionInfo(xml, "v1.50.0"),
            /not a KST4Contest release URL/
        );
    } finally {
        if (original === undefined) {
            delete process.env.GITHUB_REPOSITORY;
        } else {
            process.env.GITHUB_REPOSITORY = original;
        }
    }
});

test("rejects a malformed GITHUB_REPOSITORY", async () => {
    const original = process.env.GITHUB_REPOSITORY;
    process.env.GITHUB_REPOSITORY = "evil/../repo?x";

    try {
        await assert.rejects(
            withGithub([release()], generateVersionInfo),
            /GITHUB_REPOSITORY/
        );
    } finally {
        if (original === undefined) {
            delete process.env.GITHUB_REPOSITORY;
        } else {
            process.env.GITHUB_REPOSITORY = original;
        }
    }
});

const PACKAGES_BLOCK =
    `    <updatePackages formatVersion="1" semanticVersion="1.41.1">
        <updatePackage>
            <packageType>windows-msi</packageType>
            <architecture>x86_64</architecture>
            <fileName>KST4Contest-v1.41.1-windows-x64.msi</fileName>
            <fileSizeBytes>142335488</fileSizeBytes>
        </updatePackage>
    </updatePackages>
`;

function withBlock(block) {
    return VALID_XML.replace(
        "    <needUpdateSinceLastVersion>",
        block + "    <needUpdateSinceLastVersion>"
    );
}

test("accepts a well-formed updatePackages block", () => {
    assert.equal(
        validateVersionInfo(withBlock(PACKAGES_BLOCK), "v1.41.1")
            .semanticVersion,
        "1.41.1"
    );
});

test("rejects invalid updatePackages blocks", () => {
    const cases = [
        ["semanticVersion", PACKAGES_BLOCK.replace('semanticVersion="1.41.1"', 'semanticVersion="1.41.0"'), /semanticVersion/],
        ["formatVersion", PACKAGES_BLOCK.replace('formatVersion="1"', 'formatVersion="2"'), /formatVersion/],
        ["packageType", PACKAGES_BLOCK.replace("windows-msi", "windows-exe"), /packageType/],
        ["fileName", PACKAGES_BLOCK.replace("KST4Contest-v1.41.1-windows-x64.msi", "../x.msi"), /fileName/],
        ["size zero", PACKAGES_BLOCK.replace("142335488", "0"), /fileSizeBytes/],
        ["size 1 GiB", PACKAGES_BLOCK.replace("142335488", String(1024 ** 3)), /fileSizeBytes/],
        ["size text", PACKAGES_BLOCK.replace("142335488", "big"), /fileSizeBytes/],
        [
            "duplicate",
            PACKAGES_BLOCK.replace(
                "    </updatePackages>",
                PACKAGES_BLOCK.match(/ {8}<updatePackage>[\s\S]*?<\/updatePackage>\n/)[0]
                + "    </updatePackages>"
            ),
            /duplicate/
        ]
    ];

    for (const [label, block, message] of cases) {
        assert.throws(
            () => validateVersionInfo(withBlock(block), "v1.41.1"),
            message,
            label
        );
    }
});

test("requires exactly seven changeLog children in the old order", () => {
    const swapped = VALID_XML.replace(
        "        <added></added>\n        <changed></changed>\n",
        "        <changed></changed>\n        <added></added>\n"
    );
    const extra = VALID_XML.replace(
        "        <removed></removed>",
        "        <removed></removed>\n        <extra></extra>"
    );

    assert.throws(() => validateVersionInfo(swapped, "v1.41.1"), /changeLog/);
    assert.throws(() => validateVersionInfo(extra, "v1.41.1"), /changeLog/);
});

test("allows at most three children in a bug entry", () => {
    const bug = (children) =>
        VALID_XML.replace(
            "    <changeLog>",
            `    <bugsReported><bug>${children}</bug></bugsReported>\n    <changeLog>`
        );

    assert.doesNotThrow(() =>
        validateVersionInfo(
            bug("<bugdescription>a</bugdescription><state>open</state>"),
            "v1.41.1"
        )
    );
    assert.throws(
        () =>
            validateVersionInfo(
                bug("<a>1</a><b>2</b><c>3</c><d>4</d>"),
                "v1.41.1"
            ),
        /<bug>/
    );
});

test("reads tags that carry attributes", () => {
    const xml = VALID_XML.replace(
        "<semanticVersion>1.41.1</semanticVersion>",
        '<semanticVersion lang="x">1.41.1</semanticVersion>'
    );

    assert.equal(
        validateVersionInfo(xml, "v1.41.1").semanticVersion,
        "1.41.1"
    );
});

test("a short change list stays as it is", () => {
    assert.equal(generateVersionInfo.shortenChanges("- one\n- two", 300), "- one\n- two");
    assert.equal(generateVersionInfo.shortenChanges("- one\n- two", 11), "- one\n- two");
});

test("a long change list ends after its last complete line", () => {
    assert.equal(generateVersionInfo.shortenChanges("- one\n- two\n- three", 14), "- one\n- two");
    assert.equal(generateVersionInfo.shortenChanges("- one\r\n- two\r\n- three", 16), "- one\r\n- two");
    // The limit falls exactly on the line break: the line before it is complete.
    assert.equal(generateVersionInfo.shortenChanges("- one\n- two\n- three", 11), "- one\n- two");
});

test("a first line above the limit is cut between words and marked", () => {
    assert.equal(generateVersionInfo.shortenChanges("- alpha beta gamma", 14), "- alpha beta\u2026");
    assert.equal(generateVersionInfo.shortenChanges("abcdefghij", 5), "abcd\u2026");
    // Cutting at the only space would leave nothing but the list dash.
    assert.equal(generateVersionInfo.shortenChanges("- abcdefghijkl", 10), "- abcdefg\u2026");
});
