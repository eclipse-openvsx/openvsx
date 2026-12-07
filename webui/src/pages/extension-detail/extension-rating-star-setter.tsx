/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { FunctionComponent, ReactNode } from 'react';
import { Box, IconButton } from '@mui/material';
import StarIcon from '@mui/icons-material/Star';
import StarBorderIcon from '@mui/icons-material/StarBorder';
import { StarRating } from '../../extension-registry-types';

export const ExtensionRatingStarSetter: FunctionComponent<ExtensionRatingStarSetterProps> = props => {
    const renderStarButton = (number: StarRating): ReactNode => {
        return (
            <IconButton
                key={'starbtn' + number}
                aria-label={number === 1 ? '1 star' : `${number} stars`}
                onClick={() => props.handleRatingChange(number)}>
                {number <= props.rating ? <StarIcon /> : <StarBorderIcon />}
            </IconButton>
        );
    };

    const renderStars = (): ReactNode[] => {
        const stars: ReactNode[] = [];
        for (let i = 1; i <= 5; i++) {
            stars.push(renderStarButton(i as StarRating));
        }
        return stars;
    };

    return <Box>{renderStars()}</Box>;
};

export interface ExtensionRatingStarSetterProps {
    rating: StarRating;
    handleRatingChange: (rating: StarRating) => void;
}
