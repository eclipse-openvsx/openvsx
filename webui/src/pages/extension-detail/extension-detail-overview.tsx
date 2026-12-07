/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { FunctionComponent, ReactNode, useContext, useMemo } from 'react';
import {
    Box,
    Theme,
    Typography,
    Button,
    Link,
    NativeSelect,
    SxProps,
    styled,
    Grid,
    Stack,
    Tooltip
} from '@mui/material';
import { Link as RouteLink, useNavigate } from 'react-router';
import HomeIcon from '@mui/icons-material/Home';
import GitHubIcon from '@mui/icons-material/GitHub';
import BugReportIcon from '@mui/icons-material/BugReport';
import QuestionAnswerIcon from '@mui/icons-material/QuestionAnswer';
import InfoOutlinedIcon from '@mui/icons-material/InfoOutlined';
import { MainContext } from '../../context';
import { addQuery, createRoute, formatFileSize, getTargetPlatformDisplayName, getEngineDisplayName } from '../../utils';
import { DelayedLoadIndicator } from '../../components/delayed-load-indicator';
import { SanitizedMarkdown } from '../../components/sanitized-markdown';
import { Timestamp } from '../../components/timestamp';
import { Extension, ExtensionReference, VERSION_ALIASES } from '../../extension-registry-types';
import { ExtensionListRoutes } from '../extension-list/extension-list-routes';
import { ExtensionDetailRoutes } from './extension-detail-routes';
import { ExtensionDetailDownloadsMenu } from './extension-detail-downloads-menu';
import { ExtensionDetailInstallMenu } from './extension-detail-install-menu';
import { WeeklyDownloads } from './weekly-downloads';
import { useExtensionReadme } from './use-extension-details';

const NO_README = '## No README available';

export const ExtensionDetailOverview: FunctionComponent<ExtensionDetailOverviewProps> = props => {
    const { pageSettings } = useContext(MainContext);
    const navigate = useNavigate();
    const { data: readmeContent, isLoading: readmeLoading } = useExtensionReadme(props.extension);
    const readme = props.extension.files.readme ? readmeContent : NO_README;

    const worksWithEngines = useMemo(() => {
        const engines = props.extension.engines;
        if (engines == null) {
            return null;
        }

        const data = Object.keys(engines)
            .map(engine => ({
                key: engine,
                name: getEngineDisplayName(engine),
                version: engines[engine]
            }))
            .filter(d => d.name); // only display engines with a known display name

        return (
            <>
                <Grid item xs='auto'>
                    <Stack spacing={0.5}>
                        {data.map(d => (
                            <Box
                                component='span'
                                key={d.key}
                                sx={{ color: 'primary.dark', fontWeight: 'fontWeightBold' }}>
                                {d.name}:
                            </Box>
                        ))}
                    </Stack>
                </Grid>
                <Grid item xs>
                    <Stack spacing={0.5}>
                        {data.map(d => (
                            <Box component='span' key={d.key}>
                                {d.version}
                            </Box>
                        ))}
                    </Stack>
                </Grid>
            </>
        );
    }, [props.extension.engines]);

    const worksWithTargetPlatforms = useMemo(() => {
        return (
            <Grid item xs={12}>
                <Box component='span' sx={{ color: 'primary.dark', fontWeight: 'fontWeightBold' }}>
                    Target Platforms:
                </Box>
                {Object.keys(props.extension.downloadSizes ?? {}).length > 0 ? (
                    <Tooltip title='Download sizes; the installed size is larger.'>
                        <Box component='span' tabIndex={0} sx={{ ml: 0.5, color: 'text.secondary', cursor: 'help' }}>
                            <InfoOutlinedIcon fontSize='inherit' sx={{ verticalAlign: 'top' }} />
                        </Box>
                    </Tooltip>
                ) : null}
                <Stack component='ul' spacing={0.5} sx={{ m: 0, mt: 0.5, p: 0, listStyle: 'none' }}>
                    {Object.keys(props.extension.downloads).map(targetPlatform => {
                        const displayName = getTargetPlatformDisplayName(targetPlatform);
                        const size = props.extension.downloadSizes?.[targetPlatform];
                        return displayName ? (
                            <Box component='li' key={targetPlatform} sx={{ display: 'flex', flexWrap: 'wrap' }}>
                                <Box component='span' sx={{ minWidth: '12rem', pr: 2 }}>
                                    {displayName}
                                </Box>
                                {size === undefined ? null : <span>{formatFileSize(size)}</span>}
                            </Box>
                        ) : null;
                    })}
                </Stack>
            </Grid>
        );
    }, [props.extension.downloads, props.extension.downloadSizes]);

    const renderVersionSection = (): ReactNode => {
        const { extension } = props;
        const allVersions = Object.keys(extension.allVersions).filter(version => VERSION_ALIASES.indexOf(version) < 0);
        return (
            <>
                <Typography variant='h6'>Version</Typography>
                {allVersions.length === 1 ? (
                    <Typography variant='body1' display='inline'>
                        {allVersions[0]}
                    </Typography>
                ) : (
                    <NativeSelect
                        name='Version'
                        value={extension.version}
                        onChange={event => props.selectVersion(event.target.value)}
                        inputProps={{ 'aria-label': 'Version' }}>
                        {allVersions.map(version => (
                            <option key={version}>{version}</option>
                        ))}
                    </NativeSelect>
                )}
                {extension.preRelease ? (
                    <Box component='span' sx={{ color: 'primary.dark', fontStyle: 'italic', ml: 2, p: '4px' }}>
                        (pre-release version)
                    </Box>
                ) : (
                    ''
                )}
                {extension.timestamp ? (
                    <Box mt={1} mb={1}>
                        Published <Timestamp value={extension.timestamp} />
                    </Box>
                ) : null}
            </>
        );
    };

    const renderIdentifierSection = (): ReactNode => {
        return (
            <>
                <Typography variant='h6'>Unique Identifier</Typography>
                <Typography variant='body2'>
                    <code>{`${extension.namespace}.${extension.name}`}</code>
                </Typography>
            </>
        );
    };

    const renderAliasesSection = (otherAliases: string[], sx: SxProps<Theme>): ReactNode => {
        const { extension } = props;
        const aliasButtons = otherAliases.length
            ? otherAliases.map(alias => {
                  const arr = [ExtensionDetailRoutes.ROOT, extension.namespace, extension.name];
                  if (alias !== 'latest') {
                      arr.push(alias);
                  }

                  const route = createRoute(arr);
                  return (
                      <Button
                          sx={sx}
                          size='small'
                          variant='outlined'
                          key={alias}
                          title={`Switch to version with "${alias}" alias`}
                          onClick={() => navigate(route)}>
                          {alias}
                      </Button>
                  );
              })
            : '';
        return (
            <>
                <Typography variant='h6'>Version Alias{extension.versionAlias.length > 1 ? 'es' : ''}</Typography>
                {extension.versionAlias.map((alias, idx) => (
                    <Box component='span' key={alias} sx={{ color: 'primary.dark', fontWeight: 'fontWeightBold' }}>
                        {idx > 0 ? ', ' : ''}
                        {alias}
                    </Box>
                ))}
                {aliasButtons ? (
                    <>
                        {extension.versionAlias.length > 0 ? ' ' : ''}Switch to {aliasButtons}
                    </>
                ) : (
                    ''
                )}
            </>
        );
    };

    const renderButtonList = (
        kind: 'category' | 'search',
        title: string,
        arr: string[],
        sx: SxProps<Theme>
    ): ReactNode => {
        const filtered = Array.from(new Set(arr)).sort((a, b) => a.localeCompare(b));
        return (
            <>
                <Typography variant='h6'>{title}</Typography>
                {filtered.map((buttonLabel: string) => (
                    <Button
                        sx={sx}
                        size='small'
                        variant='outlined'
                        key={buttonLabel}
                        title={
                            kind === 'category'
                                ? `Search for extensions in "${buttonLabel}" category`
                                : `Search for extensions containing "${buttonLabel}"`
                        }
                        onClick={() => {
                            const route = addQuery(ExtensionListRoutes.MAIN, [{ key: kind, value: buttonLabel }]);
                            navigate(route);
                        }}>
                        {buttonLabel}
                    </Button>
                ))}
            </>
        );
    };

    const renderResourceLink = (label: string, resourceLink: SxProps<Theme>, href?: string): ReactNode => {
        if (!href || !(href.startsWith('http') || href.startsWith('mailto'))) {
            return '';
        }
        let icon: ReactNode;
        if (label === 'Homepage') {
            icon = <HomeIcon fontSize='small' />;
        } else if (label === 'Repository' && href.startsWith('https://github.com/')) {
            icon = <GitHubIcon fontSize='small' />;
        } else if (label === 'Bugs') {
            icon = <BugReportIcon fontSize='small' />;
        } else if (label === "Q'n'A") {
            icon = <QuestionAnswerIcon fontSize='small' />;
        }
        return (
            <Box>
                <Link href={href} target='_blank' variant='body2' color='secondary' underline='hover' sx={resourceLink}>
                    {icon}&nbsp;{label}
                </Link>
            </Box>
        );
    };

    const StyledRouteLink = styled(RouteLink)(({ theme }: { theme: Theme }) => ({
        textDecoration: 'none',
        color: theme.palette.text.primary,
        '&:hover': {
            textDecoration: 'underline'
        }
    }));

    const renderExtensionRef = (ref: ExtensionReference): ReactNode => {
        return (
            <Box key={`${ref.namespace}.${ref.extension}`}>
                <StyledRouteLink to={createRoute([ExtensionDetailRoutes.ROOT, ref.namespace, ref.extension])}>
                    {ref.namespace}.{ref.extension}
                </StyledRouteLink>
            </Box>
        );
    };

    const { extension } = props;
    const tagButton = {
        fontWeight: 'normal',
        textTransform: 'none',
        mr: 0.5,
        mb: 0.5,
        padding: '1px 6px'
    };
    const resourceLink = {
        display: 'flex',
        alignItems: 'center',
        mt: 0.5
    };
    const resourcesGroup = {
        display: 'flex',
        flexDirection: 'column'
    };

    const ClaimNamespace = pageSettings.elements.claimNamespace;
    const ReportAbuse = pageSettings.elements.reportAbuse;
    const DownloadTerms = pageSettings.elements.downloadTerms;
    const otherAliases = Object.keys(extension.allVersions).filter(
        version => extension.versionAlias.indexOf(version) < 0 && VERSION_ALIASES.indexOf(version) >= 0
    );
    // filter internal tags
    const tags = extension.tags?.filter(t => !t.startsWith('__'));

    let downloadButton: ReactNode = null;
    if (extension.downloadable && extension.downloads && Object.keys(extension.downloads).length > 1) {
        downloadButton = <ExtensionDetailDownloadsMenu downloads={extension.downloads} />;
    } else if (extension.downloadable && extension.downloads && Object.keys(extension.downloads).length == 1) {
        downloadButton = (
            <Button
                variant='contained'
                color='secondary'
                sx={{ mt: 2 }}
                href={extension.downloads[Object.keys(extension.downloads)[0]]}>
                Download
            </Button>
        );
    }

    return (
        <Box
            sx={{
                display: 'flex',
                gap: 4,
                flexDirection: {
                    xs: 'column-reverse',
                    md: 'row'
                }
            }}>
            <Box flex={5} sx={{ minWidth: 0, overflow: 'auto' }}>
                {readme === undefined ? (
                    <DelayedLoadIndicator loading={readmeLoading} />
                ) : (
                    <SanitizedMarkdown content={readme || NO_README} />
                )}
            </Box>
            <Box
                sx={{
                    flex: 1,
                    display: 'flex',
                    width: '100%',
                    minWidth: { xs: 0, md: '290px' },
                    gap: 2,
                    flexDirection: 'column'
                }}>
                <WeeklyDownloads extension={extension} />
                <Box sx={resourcesGroup}>
                    <Box>{renderVersionSection()}</Box>
                    {otherAliases.length || extension.versionAlias.length ? (
                        <Box>{renderAliasesSection(otherAliases, tagButton)}</Box>
                    ) : (
                        ''
                    )}
                </Box>

                <Box sx={resourcesGroup}>
                    <Box>{renderIdentifierSection()}</Box>
                </Box>

                <Box sx={resourcesGroup}>
                    {extension.categories && extension.categories.length > 0 ? (
                        <Box>{renderButtonList('category', 'Categories', extension.categories, tagButton)}</Box>
                    ) : null}
                    {tags && tags.length > 0 ? (
                        <Box mt={extension.categories && extension.categories.length > 0 ? 2 : 0}>
                            {renderButtonList('search', 'Tags', tags, tagButton)}
                        </Box>
                    ) : null}
                </Box>
                {extension.downloads ? (
                    <Box sx={resourcesGroup}>
                        <Box>
                            <Typography variant='h6'>Works With</Typography>
                            <Grid container spacing={0.5}>
                                {worksWithEngines}
                                {worksWithTargetPlatforms}
                            </Grid>
                        </Box>
                    </Box>
                ) : null}
                <Box sx={resourcesGroup}>
                    <Box>
                        <Typography variant='h6'>Resources</Typography>
                        {renderResourceLink('Homepage', resourceLink, extension.homepage)}
                        {renderResourceLink('Repository', resourceLink, extension.repository)}
                        {renderResourceLink('Bugs', resourceLink, extension.bugs)}
                        {renderResourceLink("Q'n'A", resourceLink, extension.qna)}
                        <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 1 }}>
                            {downloadButton}
                            {extension.downloadable ? (
                                <ExtensionDetailInstallMenu namespace={extension.namespace} name={extension.name} />
                            ) : null}
                        </Box>
                        {DownloadTerms &&
                        extension.downloadable &&
                        extension.downloads &&
                        Object.keys(extension.downloads).length > 0 ? (
                            <DownloadTerms />
                        ) : null}
                    </Box>
                    {extension.bundledExtensions !== undefined && extension.bundledExtensions.length > 0 ? (
                        <Box mt={2}>
                            <Typography variant='h6'>Bundled Extensions</Typography>
                            {extension.bundledExtensions!.map(ref => renderExtensionRef(ref))}
                        </Box>
                    ) : null}
                    {extension.dependencies !== undefined && extension.dependencies.length > 0 ? (
                        <Box mt={2}>
                            <Typography variant='h6'>Dependencies</Typography>
                            {extension.dependencies!.map(ref => renderExtensionRef(ref))}
                        </Box>
                    ) : null}
                    <Box mt={2}>
                        {ClaimNamespace ? (
                            <ClaimNamespace namespace={extension.namespace} extension={extension} sx={resourceLink} />
                        ) : (
                            ''
                        )}
                        {ReportAbuse ? <ReportAbuse extension={extension} sx={resourceLink} /> : ''}
                    </Box>
                </Box>
            </Box>
        </Box>
    );
};

export interface ExtensionDetailOverviewProps {
    extension: Extension;
    selectVersion: (version: string) => void;
}
