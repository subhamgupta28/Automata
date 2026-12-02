import {useNodes, useReactFlow, ViewportPortal} from '@xyflow/react';
import Button from "@mui/material/Button";
import {updatePosition, updateVirtualDevicePosition} from "../../services/apis.jsx";
import {Card, Typography} from "@mui/material";
import SaveIcon from "@mui/icons-material/Save";
import React from "react";

export default function NodeInspector({dashboard}) {
    const {getInternalNode} = useReactFlow();
    const nodes = useNodes();

    const handleUpdate = async () => {
        nodes.map(async (node) => {
            const internalNode = getInternalNode(node.id);
            if (!internalNode) {
                return null;
            }
            if (dashboard === "v2") {
                await updateVirtualDevicePosition(
                    node.id,
                    node.position.x.toFixed(1),
                    node.position.y.toFixed(1),
                    node.measured?.width,
                    node.measured?.height
                )
            } else
                await updatePosition(node.id, node.position.x.toFixed(1), node.position.y.toFixed(1))
        });
    }

    return (
        <div>
            <Button size="small" variant='outlined' style={{marginLeft: '10px'}} aria-label="add"
                    onClick={handleUpdate}>
                <SaveIcon/> Save
            </Button>
            <ViewportPortal>
                <div className="react-flow__devtools-nodeinspector">
                    {nodes.map((node) => {
                        const internalNode = getInternalNode(node.id);
                        if (!internalNode) {
                            return null;
                        }

                        const absPosition = internalNode?.internals.positionAbsolute;

                        return (
                            <NodeInfo
                                key={node.id}
                                id={node.id}
                                selected={!!node.selected}
                                type={node.type || 'default'}
                                position={node.position}
                                absPosition={absPosition}
                                width={node.measured?.width ?? 0}
                                height={node.measured?.height ?? 0}
                                data={node.data}
                            />
                        );
                    })}
                </div>
            </ViewportPortal>
        </div>

    );
}

function NodeInfo({id, type, selected, position, absPosition, width, height, data}) {
    if (!width || !height) {
        return null;
    }


    return (
        <Card
            elevation={12}
            className="react-flow__devtools-nodeinfo"
            style={{
                position: 'absolute',
                transform: `translate(${absPosition.x}px, ${absPosition.y + height}px)`,
                // width: width * 2,
                padding: '10px',
                marginLeft: '15px',
                border: "1.5px solid rgba(255,255,255,0.2)",
                // background: "transparent",
                borderRadius: '0px 0px 18px 18px',
            }}
        >


            {/*<div>id: {id}</div>*/}
            {/*<div>type: {type}</div>*/}
            {/*<div>selected: {selected ? 'true' : 'false'}</div>*/}
            <Typography fontSize={10}>
                position: {position.x.toFixed(1)}, {position.y.toFixed(1)}
            </Typography>
            <Typography fontSize={10}>
                dimensions: {width} × {height}
            </Typography>
            {/*<div>data: {JSON.stringify(data, null, 2)}</div>*/}
        </Card>
    );
}