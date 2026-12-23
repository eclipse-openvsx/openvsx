/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

export type UrlString = string;
export type TimestampString = string;

export interface SuccessResult {
    success: string;
}
export function isSuccess(obj: unknown): obj is SuccessResult {
    const success = (obj as SuccessResult | null | undefined)?.success;
    return typeof success === 'string';
}

export interface ErrorResult {
    error: string;
}
export function isError(obj: unknown): obj is ErrorResult {
    const error = (obj as ErrorResult | null | undefined)?.error;
    return typeof error === 'string' && Boolean(error);
}

export interface ReportedError {
    message: string;
    code?: number | string;
}

export interface SearchResult {
    offset: number;
    totalSize: number;
    extensions: SearchEntry[];
}

export interface SearchEntry {
    url: UrlString;
    // key: file type, value: url
    files: { [id: string]: UrlString };
    name: string;
    namespace: string;
    version: string;
    timestamp?: TimestampString;
    verified?: boolean;
    allVersions: {
        url: UrlString;
        // key: file type, value: url
        files: { [id: string]: UrlString };
        version: string;
        // key: engine, value: version constraint
        engines?: { [engine: string]: string };
    }[];
    averageRating?: number;
    reviewCount?: number;
    downloadCount?: number;
    displayName?: string;
    description?: string;
    deprecated: boolean;
}

/**
 * Registry-wide statistics for one month, as archived by the monthly job or computed on the fly for
 * the month in progress. Mirrors the server's `AdminStatisticsJson`.
 *
 * Every figure except `downloads` is a point-in-time snapshot rather than a total over the month;
 * `downloads` is the growth in `downloadsTotal` since the previous month.
 */
export interface AdminStatistics {
    year: number;
    month: number;
    extensions: number;
    downloads: number;
    downloadsTotal: number;
    publishers: number;
    averageReviewsPerExtension: number;
    namespaceOwners: number;
    extensionsByRating: { rating: number; extensions: number }[];
    publishersByExtensionsPublished: { extensionsPublished: number; publishers: number }[];
    topMostActivePublishingUsers: { userLoginName: string; publishedExtensionVersions: number }[];
    topNamespaceExtensions: { namespace: string; extensions: number }[];
    topNamespaceExtensionVersions: { namespace: string; extensionVersions: number }[];
    topMostDownloadedExtensions: { extensionIdentifier: string; downloads: number }[];
    error?: string;
}

export const VERSION_ALIASES = ['latest', 'pre-release'];

export interface Extension {
    namespaceUrl: UrlString;
    reviewsUrl: UrlString;
    // key: file type, value: url
    files: { [id: string]: UrlString };

    name: string;
    namespace: string;
    version: string;
    targetPlatform: string;
    preRelease?: boolean;
    publishedBy: UserData;
    /** True when this version was published through a trusted publishing workflow. */
    publishedWithTrustedPublishing?: boolean;
    verified: boolean;
    // key: version, value: url
    allVersions: { [version: string]: UrlString };
    active?: boolean;
    removed?: boolean;
    reviewStatus?: 'published' | 'under_review' | 'rejected';
    reviewMessage?: string;
    // True when this version's latest scan found that its namespace already exists in a referenced
    // external gallery and is not verified - the namespace needs to be verified/claimed to activate it.
    namespaceOwnershipConflict?: boolean;

    averageRating?: number;
    downloadCount: number;
    reviewCount: number;

    versionAlias: string[];
    timestamp: TimestampString;
    preview?: boolean;
    displayName?: string;
    namespaceDisplayName: string;
    description?: string;

    // key: engine, value: version constraint
    engines?: Record<string, string>;
    categories?: string[];
    tags?: string[];
    license?: string;
    homepage?: string;
    repository?: string;
    bugs?: string;
    markdown?: 'github' | 'standard';
    galleryColor: string;
    galleryTheme: 'light' | 'dark' | '';
    qna?: UrlString | 'marketplace' | 'false';
    badges?: Badge[];
    dependencies?: ExtensionReference[];
    bundledExtensions?: ExtensionReference[];

    // key: target platform, value: download link
    downloads: { [targetPlatform: string]: UrlString };
    // key: target platform, value: size in bytes of the package behind its download link. A platform is
    // absent where the registry does not know the size, and this is the download size, not the installed one.
    downloadSizes?: { [targetPlatform: string]: number };
    allTargetPlatformVersions?: VersionTargetPlatforms[];

    deprecated: boolean;
    replacement?: {
        url: string;
        displayName: string;
    };
    downloadable: boolean;
}

export interface Badge {
    url: UrlString;
    href: UrlString;
    description: string;
}

export interface ExtensionReference {
    namespace: string;
    extension: string;
    version?: string;
}

export interface TargetPlatformActive {
    targetPlatform: string;
    active: boolean;
    // Whether this target platform version has been removed (soft-deleted). A removed version is a
    // permanent tombstone: hidden and non-republishable. Only an admin purge frees it.
    removed: boolean;
}

export interface VersionTargetPlatforms {
    version: string;
    targetPlatforms: TargetPlatformActive[];
    // Whether the current user may delete this version. Omitted (undefined) in contexts where deletion
    // is unrestricted (admin) or not applicable (public); explicitly false for namespace members who
    // did not publish this version and therefore may only delete their own versions.
    canDelete?: boolean;
}

export type StarRating = 1 | 2 | 3 | 4 | 5;
export interface NewReview {
    rating: StarRating;
    title?: string;
    comment: string;
}

export interface ExtensionReview extends NewReview {
    user: UserData;
    timestamp: TimestampString;
}

export interface ExtensionReviewList {
    postUrl: UrlString;
    deleteUrl: UrlString;
    reviews: ExtensionReview[];
}

export interface UserData {
    loginName: string;
    tokensUrl: UrlString;
    createTokenUrl: UrlString;
    fullName?: string;
    avatarUrl?: UrlString;
    homepage?: string;
    provider?: string;
    role?: string;
    /** Admin capabilities individually granted to this user, independent of role (see AdminPermission). */
    permissions?: AdminPermission[];
    publisherAgreement?: {
        status: 'none' | 'signed' | 'outdated' | 'revoked';
        timestamp?: TimestampString;
        /** Provider of the additional login needed to sign or revoke the agreement; none if absent. */
        loginProvider?: string;
        /** Display name of the login provider; the provider id is shown if absent. */
        loginProviderName?: string;
    };
    additionalLogins?: UserData[];
    /** Lifetimes, in days, offered for a new access token; empty or absent when tokens do not expire. */
    tokenExpirationDays?: number[];
    /** The configured lifetime in days, applied when a new access token does not name one. */
    tokenExpirationDefaultDays?: number;
    /** Markdown the server asks to show where an access token is created; absent when there is none. */
    tokenCreationMessage?: string;
    /** Markdown the server asks to show in place of the access tokens page's own description. */
    tokenPageMessage?: string;
    /** Markdown the server asks to promote in a highlighted box on the access tokens page. */
    tokenPagePromo?: string;
}

/**
 * A single admin capability. The server owns the set (deployments may register their own); a user
 * with role 'admin' implicitly has every one without it appearing in `permissions`.
 */
export type AdminPermission = string;

/** The permissions built into Open VSX. */
export const ADMIN_PERMISSIONS = {
    manageNamespaces: 'manage_namespaces',
    manageExtensions: 'manage_extensions',
    managePublishers: 'manage_publishers',
    manageScans: 'manage_scans',
    manageConsistency: 'manage_consistency',
    manageCaches: 'manage_caches',
    manageSearchIndex: 'manage_search_index',
    manageSettings: 'manage_settings',
    viewReports: 'view_reports'
} as const satisfies Record<string, AdminPermission>;

/**
 * The admin access a user should end up with, as a whole rather than a delta: `permissions`
 * replaces whatever they hold now, and `role: 'none'` removes their role.
 */
export interface UserAccess {
    role: 'admin' | 'privileged' | 'none';
    permissions: AdminPermission[];
}

export interface UserRelationships {
    user: UserData;
    namespaces: NamespaceDetails[];
}

export interface UserSearchResult {
    content: UserRelationships[];
    page: {
        size: number;
        number: number;
        totalElements: number;
        totalPages: number;
    };
}

export function isEqualUser(u1: UserData, u2: UserData): boolean {
    return u1.loginName === u2.loginName;
}

/** What a personal access token may do. */
export type AccessTokenAccess = 'readOnly' | 'publishOnly' | 'readWrite';

export interface PersonalAccessToken {
    id: number;
    value?: string;
    createdTimestamp: TimestampString;
    accessedTimestamp?: TimestampString;
    expiresTimestamp?: TimestampString;
    notified?: boolean;
    description: string;
    deleteTokenUrl: UrlString;
    access?: AccessTokenAccess;
    scopeNamespace?: string;
    scopeExtension?: string;
}

export const CATEGORIES = [
    'AI',
    'Programming Languages',
    'Snippets',
    'Linters',
    'Themes',
    'Debuggers',
    'Formatters',
    'Keymaps',
    'SCM Providers',
    'Other',
    'Extension Packs',
    'Language Packs',
    'Data Science',
    'Machine Learning',
    'Visualization',
    'Notebooks'
] as const;

export type ExtensionCategory = (typeof CATEGORIES)[number];

export interface CsrfTokenJson {
    value: string;
    header: string;
}

export interface NamespaceMembership {
    namespace: string;
    role: MembershipRole;
    user: UserData;
}

export interface NamespaceMembershipList {
    namespaceMemberships: NamespaceMembership[];
}

export interface Namespace {
    name: string;
    extensions: { [key: string]: string };
    verified: boolean;
    membersUrl: UrlString;
    roleUrl: UrlString;
    detailsUrl: UrlString;
    // present only when the current user may manage trusted publishers for this namespace
    trustedPublishingUrl?: UrlString;
}

export interface NamespaceDetails {
    name: string;
    displayName: string;
    description?: string;
    logo?: UrlString;
    logoBytes?: string;
    website?: UrlString;
    supportLink?: UrlString;
    socialLinks: { [key: string]: UrlString | undefined };
    extensions?: SearchEntry[];
}

export interface TrustedPublisherInput {
    key: string;
    // form label / help text for the field
    description: string;
    optional: boolean;
}

export interface TrustedPublisherProvider {
    id: string;
    name: string;
    url: UrlString;
    registrationInputs: TrustedPublisherInput[];
}

export interface TrustedPublisherStatus {
    enabled: boolean;
    allowed: boolean;
    // present only when the feature is enabled and the current user is allowed to use it
    trustedPublisherProviders?: TrustedPublisherProvider[];
}

export interface TrustedPublisherRequest {
    provider: string;
    namespace: string;
    extension: string;
    registration: { [key: string]: string };
}

export interface TrustedPublisher {
    id: number;
    provider: string;
    namespace: string;
    extension: string;
    registration: { [key: string]: string };
    createdTimestamp?: TimestampString;
    // set while the registration of a private repository waits for the first publish that completes it
    pending?: boolean;
    // returned once, in the response to the registration that created the pending registration
    registrationCode?: string;
    registrationCodeExpiry?: TimestampString;
}

/** A trusted publisher as the admin dashboard lists it; it never carries the registration code. */
export interface AdminTrustedPublisher {
    id: number;
    namespace: string;
    extension: string;
    provider: string;
    // absent once the provider is no longer configured
    providerName?: string;
    // an inactive provider's registrations cannot publish and are hidden from the namespace owners
    providerActive: boolean;
    registration: { [key: string]: string };
    createdBy: UserData;
    createdTimestamp: TimestampString;
    pending: boolean;
    registrationCodeExpiry?: TimestampString;
}

export interface TrustedPublisherSearchResult {
    content: AdminTrustedPublisher[];
    page: {
        size: number;
        number: number;
        totalElements: number;
        totalPages: number;
    };
}

export interface TrustedPublisherSearchParams {
    // text filters match anywhere in the value, case-insensitively
    namespace?: string;
    extension?: string;
    // a registration value, or its owner/repo or namespace/project path
    repository?: string;
    provider?: string;
    status?: 'active' | 'pending' | 'expired';
    // server-side order, e.g. 'extension,asc'; newest first when omitted
    sort?: string;
    page: number;
    size: number;
}

/**
 * How a trusted publishing provider stands in the instance configuration: `active` is configured and listed
 * as active, `inactive` configured only, `unconfigured` listed as active without a definition (so unusable),
 * and `removed` neither, known only from its registrations.
 */
export type TrustedPublishingProviderState = 'active' | 'inactive' | 'unconfigured' | 'removed';

/** A provider with its registration counts; name, URL and issuer are absent when it is not configured. */
export interface AdminTrustedPublishingProvider {
    id: string;
    name?: string;
    url?: string;
    issuer?: string;
    state: TrustedPublishingProviderState;
    active: number;
    pending: number;
    expired: number;
}

/** The trusted publishing setup of the instance; while not `enabled`, no provider accepts publish requests. */
export interface AdminTrustedPublishing {
    enabled: boolean;
    audience?: string;
    tokenLifetimeSeconds: number;
    providers: AdminTrustedPublishingProvider[];
}

export interface TrustedPublisherList {
    trustedPublishers: TrustedPublisher[];
    // extensions a trusted publisher can still be registered for: active, and not registered yet
    // (the server allows at most one registration per extension)
    registrableExtensions: string[];
}

export interface PublisherInfo {
    user: UserData;
    extensions: Extension[];
    activeAccessTokenNum: number;
}

export interface TargetPlatformVersion {
    targetPlatform: string;
    version: string;
    checked: boolean;
}

export interface RegistryVersion {
    version: string;
    /** Default limit in bytes, applied when neither a namespace nor an extension override applies. */
    maxExtensionSize?: number;
    /** Largest package the registry accepts from any namespace: the default raised by the highest override. */
    maxExtensionSizeCeiling?: number;
}

/** One bucket of the download time series: `t` is the UTC bucket start (yyyy-MM-dd). */
export interface DownloadSeriesPoint {
    t: string;
    count: number;
}

export interface DownloadSeries {
    points: DownloadSeriesPoint[];
}

export interface LoginProviders {
    loginProviders: Record<string, string>;
}

export type MembershipRole = 'contributor' | 'owner';
export type SortBy = 'relevance' | 'timestamp' | 'rating' | 'downloadCount';
export type SortOrder = 'asc' | 'desc';

// Scan and file decision types (used by admin scan UI)
export interface ScanResultJson {
    id: string;
    namespace: string;
    extensionName: string;
    version: string;
    displayName: string;
    publisher: string;
    extensionIcon?: string;
    downloadUrl?: string;
    publisherUrl?: string;
    status: string;
    dateScanStarted: string;
    dateScanEnded?: string;
    errorMessage?: string;
    dateQuarantined?: string;
    dateRejected?: string;
    threats?: Array<{
        id: string;
        fileName: string;
        fileHash: string;
        type: string;
        severity?: string;
        reason: string;
        fileExtension: string;
        dateDetected: string;
        ruleName: string;
        enforcedFlag?: boolean;
    }>;
    validationFailures?: Array<{
        id: string;
        type: string;
        ruleName: string;
        reason: string;
        dateDetected: string;
        enforcedFlag: boolean;
    }>;
    adminDecision?: {
        decision: string;
        decidedBy: string;
        dateDecided: string;
    };
}

export interface ScanCounts {
    STARTED: number;
    VALIDATING: number;
    SCANNING: number;
    PASSED: number;
    QUARANTINED: number;
    AUTO_REJECTED: number;
    ERROR: number;
    ALLOWED: number;
    BLOCKED: number;
    NEEDS_REVIEW: number;
}

export interface ScanResultsResponse {
    success?: string;
    warning?: string;
    error?: string;
    offset: number;
    totalSize: number;
    scans: ScanResultJson[];
}

export interface ScanFilterOptions {
    validationTypes: string[];
    threatScannerNames: string[];
}

export interface FileDecisionJson {
    id: string;
    fileName: string;
    fileHash: string;
    fileType: string;
    decision: string;
    decidedBy: string;
    dateDecided: string;
    displayName: string;
    namespace: string;
    extensionName: string;
    publisher: string;
    version: string;
    scanId?: string;
}

export interface FilesResponse {
    success?: string;
    warning?: string;
    error?: string;
    offset: number;
    totalSize: number;
    files: FileDecisionJson[];
}

export interface FileDecisionCountsJson {
    allowed: number;
    blocked: number;
    total: number;
}

export interface ScanDecisionRequest {
    scanIds: string[];
    decision: string;
}

export interface ScanDecisionResult {
    scanId: string;
    success: boolean;
    error?: string;
}

export interface ScanDecisionResponse {
    processed: number;
    successful: number;
    failed: number;
    results: ScanDecisionResult[];
}

export interface FileDecisionRequest {
    fileHashes: string[];
    decision: string;
}

export interface FileDecisionResult {
    fileHash: string;
    success: boolean;
    error?: string;
}

export interface FileDecisionResponse {
    processed: number;
    successful: number;
    failed: number;
    results: FileDecisionResult[];
}

export interface FileDecisionDeleteRequest {
    fileIds: string[];
}

export interface FileDecisionDeleteResult {
    fileId: string;
    success: boolean;
    error?: string;
}

export interface FileDecisionDeleteResponse {
    processed: number;
    successful: number;
    failed: number;
    results: FileDecisionDeleteResult[];
}

export interface SizeOverride {
    id: number;
    namespace: string;
    /** Absent means the override applies to the whole namespace. */
    extension?: string;
    /** Maximum package size in bytes. */
    maxSize: number;
}

export interface SizeOverrideList {
    sizeOverrides: SizeOverride[];
    /** Read-only: neither a size override nor the registry-wide default can be raised past this ceiling. */
    maxOverrideSize: number;
}

/** An extension as the name squatting dashboard shows it. */
export interface NameSquattingExtension {
    namespace: string;
    name: string;
    /** A display name of one of its active versions. */
    displayName?: string;
    downloadCount: number;
    /** UTC timestamp of its first publication. */
    publishedDate?: string;
    activeVersionCount: number;
    active: boolean;
}

export type NameSquattingField = 'NAME' | 'DISPLAY_NAME';

/** How a look-alike's name compares with the extension published first. */
export interface NameSquattingMatch {
    field: NameSquattingField;
    /** The value of the extension published first. */
    value: string;
    lookalikeValue: string;
    /** Trigram similarity, from 0 to 1. */
    similarity: number;
    /** Equal ignoring case and surrounding whitespace; a similarity of 1 alone does not imply it. */
    exact: boolean;
}

export interface NameSquattingLookalike {
    extension: NameSquattingExtension;
    /** Closest first. */
    matches: NameSquattingMatch[];
    /** Trigram similarity of the two namespace names, from 0 to 1. */
    namespaceSimilarity: number;
    /** UTC timestamp of the latest flag of either extension, absent for a display name only shared. */
    flaggedAt?: string;
}

/** An extension and the later extensions that resemble it. */
export interface NameSquattingGroup {
    anchor: NameSquattingExtension;
    lookalikes: NameSquattingLookalike[];
}

/** Where a page of collisions ended; pass it back unchanged to load the next one. */
export interface NameSquattingCursor {
    /** When the last flagged extension listed was flagged, absent on the first page. */
    flaggedBefore?: string;
    /** The scan that flagged the last flagged extension listed, absent on the first page. */
    flaggedBeforeScanId?: number;
    /** The last extension listed for sharing a display name, absent until the flagged ones run out. */
    afterId?: number;
}

export interface NameSquattingCollisions {
    groups: NameSquattingGroup[];
    next: NameSquattingCursor;
    hasMore: boolean;
}

export interface NameSquattingAllowRequest {
    namespace: string;
    extension: string;
    otherNamespace: string;
    otherExtension: string;
    reason?: string;
}

/** A pair an admin allowed. */
export interface NameSquattingAllow {
    id: number;
    other: NameSquattingExtension;
    field: NameSquattingField | 'NAMESPACE';
    similarity: number;
    /** The allowed extension's value when it was allowed. */
    value: string;
    /** The other extension's value when it was allowed. */
    otherValue: string;
    /** Whether either value has changed since. */
    renamed: boolean;
    reason?: string;
    /** Login name of the admin, absent once that user is gone. */
    decidedBy?: string;
    decidedAt: string;
}

/** An allowed extension and the pairs it was allowed in. */
export interface NameSquattingAllowlistGroup {
    extension: NameSquattingExtension;
    allows: NameSquattingAllow[];
}

export interface NameSquattingAllowlist {
    groups: NameSquattingAllowlistGroup[];
    page: number;
    hasMore: boolean;
}

export interface Log {
    timestamp: string;
    user: string;
    message: string;
}

export interface LogPageableList {
    content: Log[];
    page: {
        size: number;
        number: number;
        totalElements: number;
        totalPages: number;
    };
}

export type BannerSeverity = 'info' | 'warning';

/**
 * The settings the registry serves to every visitor. While the banner is switched on all four
 * properties are present; while it is off, none are.
 */
export interface SiteSettings {
    bannerEnabled?: boolean;
    bannerMessage?: string;
    bannerSeverity?: BannerSeverity;
    bannerDismissId?: string;
    /** Whether the weekly downloads card is shown: configured on the server and switched on by an admin. */
    downloadAnalyticsVisible?: boolean;
}

/** Runtime settings as an admin reads them. A save sends a `Partial` of this, only what changed. */
export interface Settings extends SiteSettings {
    readOnly: boolean;
    /** Default max extension package size in bytes, applied when no namespace/extension override exists. */
    maxExtensionSize: number;
    /** Read-only: neither maxExtensionSize nor a size override can be raised past this ceiling. */
    maxOverrideSize: number;
    /**
     * Shows the weekly downloads card on extension pages. Off until an admin switches it on, and
     * absent where the server has no download analytics configured, since it cannot be switched on then.
     */
    downloadAnalyticsVisible?: boolean;
}

export interface SearchIndex {
    enabled: boolean;
    implementation: 'elasticsearch' | 'database' | 'none';
    indexExists: boolean;
    /** Absent when there is no index to count - the database engine searches the tables directly. */
    indexedDocuments?: number;
    activeExtensions: number;
    maxResultWindow?: number;
}

/**
 * One cache registered in the application. A measurement is absent rather than zero when the
 * implementation behind the cache cannot report it, so "not measured" stays distinguishable from
 * "nothing cached".
 */
export interface CacheInfo {
    /**
     * Bean name of the cache manager this cache belongs to. Cache names are unique only within a
     * manager, so the manager and the name together are what identify a cache.
     */
    manager: string;
    name: string;
    implementation: 'caffeine' | 'jcache' | 'redis' | string;
    /** Absent for implementations that cannot be counted without scanning, such as Redis. */
    entries?: number;
    /** Absent when the cache was not configured to record statistics. */
    hits?: number;
    misses?: number;
    /** Hits over lookups, 0 to 1. Absent when nothing has been looked up yet. */
    hitRate?: number;
    evictions?: number;
}

export interface CacheList {
    /**
     * Whether the caches count hits and misses at all. When false every statistic is absent because
     * nothing is counting, not because nothing is happening.
     */
    statisticsEnabled: boolean;
    caches: CacheInfo[];
}

/** The state of download analytics, for the admin dashboard. */
export interface AnalyticsStatus {
    /** Whether analytics is turned on; when false only the file counts are present. */
    enabled: boolean;
    /** Whether the time-series database is reachable right now. */
    available?: boolean;
    /** ISO 8601 UTC time since which the database has been reachable, or unreachable. */
    since?: string;
    /** ISO 8601 UTC time of the last probe of the database. */
    lastProbe?: string;
    /** Why the last probe failed; absent once a probe succeeded. */
    lastError?: string;
    /** Ingested log files kept until their events can be stored. */
    pendingFiles: number;
    /** Log files that failed ingestion and await manual attention. */
    failedFiles: number;
}

/** Why a search returned what it returned, in the order it returned it. */
export interface SearchExplain {
    query: string;
    totalHits: number;
    references: SearchExplainReferences;
    entries: SearchExplainEntry[];
}

/**
 * The registry-wide values the relevance terms are measured against. They belong to the registry rather
 * than to any extension, and are the usual reason a term contributes nothing: a downloads term divided by
 * a maximum in the tens of millions is near zero for almost everything.
 */
export interface SearchExplainReferences {
    maxDownloadCount: number;
    oldestTimestamp?: string;
    averageReviewRating: number;
}

/** One step of the engine's account of a score: what it was worth, and the steps that produced it. */
export interface SearchScoreDetail {
    description: string;
    value: number;
    details: SearchScoreDetail[];
    /** Children were dropped to keep the response readable; this is not a leaf. */
    truncated: boolean;
}

export interface SearchExplainEntry {
    position: number;
    namespace: string;
    name: string;
    downloadCount: number;
    averageRating?: number;
    timestamp?: string;
    /** What the search ranked on: the text score multiplied by the stored relevance. */
    score: number;
    /** How well the query matched this document's text, recovered from the product. */
    textScore?: number;
    /** The relevance held on the indexed document, which is what actually ranked it. */
    storedRelevance: number;
    /** Recomputed now; differing from `storedRelevance` means the index has not been rebuilt since. */
    currentRelevance?: number;
    rating?: number;
    downloads?: number;
    recency?: number;
    unverified: boolean;
    /** What the unverified factor is; configurable, so how much it costs is not a constant to assume. */
    unverifiedFactor?: number;
    deprecated: boolean;
    deprecatedFactor?: number;
    /** The engine's own account of the score, which is the only view of what the text half is made of. */
    scoreDetail?: SearchScoreDetail;
}

export interface ConsistencyCheck {
    id: string;
    name: string;
    description: string;
    currentFindingsCount: number;
}

export interface ConsistencyCheckList {
    checks: ConsistencyCheck[];
}

export interface ConsistencyFinding {
    entityId: number;
    label: string;
    detail: string;
}

export interface ConsistencyFindingList {
    findings: ConsistencyFinding[];
}
