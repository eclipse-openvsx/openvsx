/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/

import { FunctionComponent, ReactNode } from 'react';
import { Divider, Typography, styled } from '@mui/material';

const Section = styled('section')(({ theme }) => ({
    display: 'flex',
    flexDirection: 'column',
    gap: theme.spacing(2)
}));

const SectionDivider = styled(Divider)(({ theme }) => ({
    marginTop: theme.spacing(0.5)
}));

/** A titled group of fields in the token creation form; `titleId` lets a field group name itself after the title. */
export const TokenFormSection: FunctionComponent<TokenFormSectionProps> = ({ title, titleId, children }) => (
    <Section aria-labelledby={titleId}>
        <div>
            <Typography id={titleId} variant='subtitle1' component='h3' fontWeight='bold'>
                {title}
            </Typography>
            <SectionDivider />
        </div>
        {children}
    </Section>
);

export interface TokenFormSectionProps {
    title: string;
    titleId: string;
    children: ReactNode;
}
