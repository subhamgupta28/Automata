import React, {useEffect, useMemo, useState} from "react";
import {
    Alert,
    Box,
    Button,
    Card,
    Chip,
    FormControl,
    InputLabel,
    MenuItem,
    Select,
    Switch,
    TextField,
    Typography,
} from "@mui/material";
import Stack from "@mui/material/Stack";
import Divider from "@mui/material/Divider";
import {useIsMobile} from "../../utils/useIsMobile.jsx";
import {useCachedDevices} from "../../services/AppCacheContext.jsx";
import {getVirtualDeviceList, saveVirtualDevice, updateShowVirtualDevice} from "../../services/apis.jsx";
import ListItem from "@mui/material/ListItem";
import ListItemText from "@mui/material/ListItemText";
import List from "@mui/material/List";
import DeviceCreateForm from "./DeviceCreateForm.jsx";
import LoadingScreen from "../../utils/LoadingScreen.jsx";

const DashboardEditor = ({change, existingDevice}) => {
    const {devices, loading, error} = useCachedDevices();
    const [selectedDeviceIds, setSelectedDeviceIds] = useState([]);
    // const [form, setForm] = useState({
    //     name: existingDevice.name || "",
    //     x: existingDevice.x || 0,
    //     y: existingDevice.y || 0,
    //     tag: existingDevice.tag || "Other",
    //     height: existingDevice.height || 200,
    //     width: existingDevice.width || 200,
    //     devices: existingDevice.devices || [],
    //     deviceIds: existingDevice.deviceIds || [],
    //     attributes: existingDevice.attributes || {},
    // });

    const [form, setForm] = useState({
        name: "",
        x: 0,
        y: 0,
        tag: "Other",
        height: 200,
        width: 200,
        deviceIds: [],
        attributes: {},
    });
    const deviceMap = useMemo(() => {
        const map = {};
        devices?.forEach((d) => (map[d.id] = d));
        return map;
    }, [devices]);

    useEffect(() => {
        if (!existingDevice || !devices?.length) return;
        console.log("exist", existingDevice)
        const deviceIds = existingDevice.deviceIds || [];
        const normalizedAttributes = {};
        let ready = true;

        deviceIds.forEach(deviceId => {
            const device = deviceMap[deviceId];

            // 🔴 ATTRIBUTES NOT READY → ABORT NORMALIZATION
            if (!device || !Array.isArray(device.attributes)) {
                ready = false;
                return;
            }

            const savedAttrs = existingDevice.attributes?.[deviceId] || [];
            const deviceAttrs = deviceMap[deviceId]?.attributes || [];

            const keyToIdMap = new Map(
                deviceAttrs.map(a => [a.key, a.id])
            );

            normalizedAttributes[deviceId] = savedAttrs
                .map(a => keyToIdMap.get(a.key))
                .filter(Boolean);
        });

        // 🔴 WAIT until ALL device attributes exist
        if (!ready) return;

        setSelectedDeviceIds(deviceIds);

        console.log("form", {
            ...existingDevice,
            deviceIds,
            attributes: normalizedAttributes,
        })
        setForm(prev => ({
            ...prev,
            ...existingDevice,
            deviceIds,
            attributes: normalizedAttributes,
        }));
    }, [existingDevice, devices, deviceMap]);


    const handleChange = (key, value) => {
        setForm((prev) => ({...prev, [key]: value}));

    };

    const handleDeviceChange = (ids) => {
        const newAttributes = {...form.attributes};

        ids.forEach(id => {
            if (!newAttributes[id]) newAttributes[id] = [];
        });

        Object.keys(newAttributes).forEach(id => {
            if (!ids.includes(id)) delete newAttributes[id];
        });

        setSelectedDeviceIds(ids);
        setForm(prev => ({
            ...prev,
            deviceIds: ids,
            attributes: newAttributes,
        }));
    };

    const handleAttributeChange = (deviceId, attrIds) => {
        setForm(prev => ({
            ...prev,
            attributes: {
                ...prev.attributes,
                [deviceId]: attrIds,
            },
        }));
    };

    const submit = () => {
        const expandedAttributes = {};

        Object.entries(form.attributes).forEach(([deviceId, attrIds]) => {
            expandedAttributes[deviceId] =
                attrIds.map(attrId =>
                    deviceMap[deviceId]?.attributes
                        ?.find(a => a.id === attrId)
                ).filter(Boolean);
        });

        const data = {
            ...form,
            attributes: expandedAttributes,
            lastModified: new Date().toISOString(),
        };
        console.log("save", data)
        saveVirtualDevice(data).then(() => change());
    };
    const handleClear = () => {
        setForm(
            {
                name: "",
                x: 0,
                y: 0,
                tag: "Other",
                height: 200,
                width: 200,
                devices: [],
                deviceIds: [],
                attributes: {},
            }
        )
        setSelectedDeviceIds([]);
    }
    const handleDisable = async (e) => {
        await updateShowVirtualDevice(existingDevice.id, e.target.checked)
    }
    if (loading) return <LoadingScreen/>;
    if (error) return <Alert severity="error">Failed to load devices</Alert>;

    return (
        <div>
            <TextField
                label="Name"
                fullWidth
                size="small"
                required
                style={{marginTop: '20px'}}
                value={form.name}
                onChange={(e) => handleChange("name", e.target.value)}
            />
            <FormControl fullWidth className='nodrag' sx={{marginBottom: 2, marginTop: 2}}>
                <InputLabel id="demo-simple-select-label">Tag</InputLabel>
                <Select
                    labelId="demo-simple-select-label"
                    id="demo-simple-select"
                    required
                    value={form.tag}
                    size='small'
                    label="Tag"
                    name="tag"
                    onChange={(e) => handleChange("tag", e.target.value)}
                    variant='outlined'>
                    <MenuItem key={'Weather'} value={'Weather'}>Weather</MenuItem>
                    <MenuItem key={'EnergyCarousel'} value={'EnergyCarousel'}> Energy Carousel</MenuItem>
                    <MenuItem key={'BatteryCardNode'} value={'BatteryCardNode'}> Battery Card</MenuItem>
                    <MenuItem key={'SystemMetrics'} value={'SystemMetrics'}> System Metrics</MenuItem>
                    <MenuItem key={'EnergyChart'} value={'EnergyChart'}> Energy Chart</MenuItem>
                    <MenuItem key={'Sensors'} value={'Sensors'}> Sensors </MenuItem>
                    <MenuItem key={'Lights'} value={'Lights'}> Lights </MenuItem>
                    <MenuItem key={'Actions'} value={'Actions'}> Actions </MenuItem>
                    <MenuItem key={'Map'} value={'Map'}> Map </MenuItem>
                    <MenuItem key={'Media'} value={'Media'}> Media </MenuItem>
                    <MenuItem key={'Other'} value={'Other'}> Other </MenuItem>
                </Select>
            </FormControl>
            <FormControl fullWidth style={{marginTop: '20px'}}>
                <InputLabel>Devices</InputLabel>
                <Select
                    multiple
                    variant="standard"
                    value={selectedDeviceIds}
                    onChange={(e) => handleDeviceChange(e.target.value)}
                    renderValue={(selected) => (
                        <Box sx={{display: "flex", flexWrap: "wrap", gap: 0.5}}>
                            {selected.map(id => (
                                <Chip key={id} label={deviceMap[id]?.name}/>
                            ))}
                        </Box>
                    )}
                >
                    {devices?.map(d => (
                        <MenuItem key={d.id} value={d.id}>
                            {d.name}
                        </MenuItem>
                    ))}
                </Select>
            </FormControl>
            {form.deviceIds.map((deviceId) => (
                <FormControl key={deviceId} fullWidth style={{marginTop: '20px'}}>
                    <InputLabel>
                        Attributes ({deviceMap[deviceId]?.name})
                    </InputLabel>
                    <Select
                        multiple
                        variant="standard"
                        size="small"
                        value={form.attributes[deviceId] || []}
                        onChange={(e) =>
                            handleAttributeChange(deviceId, e.target.value)
                        }
                        renderValue={(selected) => (
                            <Box sx={{display: "flex", flexWrap: "wrap", gap: 0.5}}>
                                {selected.map(attrId => {
                                    const attr = deviceMap[deviceId]?.attributes
                                        ?.find(a => a.id === attrId);

                                    return (
                                        <Chip
                                            key={attrId}
                                            label={attr?.key}
                                        />
                                    );
                                })}
                            </Box>
                        )}
                    >
                        {deviceMap[deviceId]?.attributes.map(attr => (
                            <MenuItem key={attr.id} value={attr.id}>
                                {attr.key}
                            </MenuItem>
                        ))}
                    </Select>
                </FormControl>
            ))}

            <Button variant="contained" size="small" fullWidth onClick={submit} style={{marginTop: '20px'}}>
                Save Virtual Device
            </Button>
            {selectedDeviceIds.length !== 0 && (
                <div>
                    <Button variant="contained" size="small" fullWidth onClick={handleClear}
                            style={{marginTop: '20px'}}>
                        Clear Selection
                    </Button>
                    <Typography style={{marginTop: '14px'}}>
                        Show in dashboard:
                        <Switch defaultChecked size="small"
                                checked={existingDevice?.active}
                                onChange={handleDisable}/>
                    </Typography>

                </div>
            )}

        </div>
    )
}

const VirtualDeviceForm = () => {
    const isMobile = useIsMobile();

    const [virtualDeviceList, setVirtualDeviceList] = useState([]);
    const [selectedDevice, setSelectedDevice] = useState(null)

    const fetch = async () => {
        const list = await getVirtualDeviceList();
        setVirtualDeviceList(list);
    }
    useEffect(() => {

        fetch();
    }, [])

    const openEditor = (a) => {
        setSelectedDevice(a)
    }


    return (
        <Box sx={{p: {xs: 1.5, md: 3}, height: {xs: 'auto', md: '100dvh'}, boxSizing: 'border-box'}}>

            <Stack direction={{xs: 'column', md: 'row'}}
                   sx={{height: {xs: 'auto', md: '80%'}, mt: '20px'}}
                   divider={<Divider orientation={isMobile ? 'horizontal' : 'vertical'} flexItem/>}
                   spacing={2}>

                <Box sx={{width: {xs: '100%', md: '30%'}, minWidth: 0}}>
                    Create Virtual Device
                    <DashboardEditor change={fetch} existingDevice={selectedDevice}/>
                </Box>
                <Box sx={{width: {xs: '100%', md: '50%'}, minWidth: 0}}>
                    <DeviceCreateForm/>
                </Box>

                <Box sx={{width: {xs: '100%', md: '20%'}, minWidth: 0}}>
                    Saved Virtual Devices
                    <List>
                        {virtualDeviceList && virtualDeviceList.map((a) => (
                            <ListItem
                                variant="outlined"
                                component={Card}
                                style={{
                                    padding: '6px', marginTop: '8px',
                                    background: 'transparent',
                                    backdropFilter: 'blur(6px)',
                                    borderColor: '#ffffff',
                                    backgroundColor: 'rgb(255 255 255 / 8%)',
                                }}
                                key={a.id}
                            >
                                <ListItemText>{a.name}</ListItemText>
                                <Button size="small" onClick={() => openEditor(a)}>
                                    Edit
                                </Button>
                            </ListItem>
                        ))}
                    </List>
                </Box>
            </Stack>
        </Box>
    );
};

export default VirtualDeviceForm;
