package com.mukutist.mflow.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mukutist.mflow.model.Connection
import com.mukutist.mflow.model.NodeCategory
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.NodePosition
import com.mukutist.mflow.model.NodeRunState
import com.mukutist.mflow.model.NodeSpec
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.ui.theme.MFlowColors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val CARD_WIDTH_DP = 178f
private const val CARD_HEADER_DP = 32f
private const val PORT_ROW_HEIGHT_DP = 24f

data class ActivePortDrag(
    val nodeId: String,
    val portId: String,
)

@Composable
fun FlowCanvas(
    workflow: WorkflowDocument,
    catalogMap: Map<String, NodeSpec>,
    selectedNodeId: String?,
    nodeStates: Map<String, NodeRunState>,
    snapToGrid: Boolean,
    onSelectNode: (String?) -> Unit,
    onMoveNode: (nodeId: String, newPos: NodePosition) -> Unit,
    onConnectPorts: (fromNode: String, fromPort: String, toNode: String, toPort: String) -> Unit,
    onDeleteConnection: (connectionId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var zoom by remember(workflow.id) {
        mutableFloatStateOf(workflow.layout.zoom.toFloat().coerceIn(0.45f, 2.0f))
    }
    var panOffset by remember(workflow.id) {
        mutableStateOf(
            Offset(
                workflow.layout.panX.toFloat(),
                workflow.layout.panY.toFloat(),
            ),
        )
    }
    var pendingOutputPort by remember { mutableStateOf<ActivePortDrag?>(null) }
    var selectedConnectionId by remember { mutableStateOf<String?>(null) }

    val cardWidthPx = with(density) { CARD_WIDTH_DP.dp.toPx() }
    val portRowPx = with(density) { PORT_ROW_HEIGHT_DP.dp.toPx() }
    val headerPx = with(density) { CARD_HEADER_DP.dp.toPx() }

    fun nodeWorldPos(nodeId: String, idx: Int): Offset {
        val pos = workflow.layout.positions[nodeId]
        val d = density.density
        return if (pos != null) {
            Offset(pos.x.toFloat() * d, pos.y.toFloat() * d)
        } else {
            Offset((40f + (idx % 3) * 230f) * d, (60f + (idx / 3) * 140f) * d)
        }
    }

    fun portWorldOffset(node: NodeInstance, idx: Int, isOutput: Boolean, portIndex: Int): Offset {
        val origin = nodeWorldPos(node.id, idx)
        val x = if (isOutput) origin.x + cardWidthPx else origin.x
        val y = origin.y + headerPx + with(density) { 10.dp.toPx() } + portIndex * portRowPx + portRowPx * 0.5f
        return Offset(x, y)
    }

    fun worldToScreen(world: Offset): Offset = world * zoom + panOffset

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MFlowColors.CanvasBg)
            .pointerInput(workflow.connections, workflow.layout.positions, zoom, panOffset) {
                detectTapGestures(
                    onTap = { tap ->
                        pendingOutputPort = null
                        onSelectNode(null)
                        var hitConn: String? = null
                        val nodeIndexMap = workflow.nodes.withIndex().associate { it.value.id to it.index }
                        for (conn in workflow.connections) {
                            val fromNode = workflow.nodes.getOrNull(nodeIndexMap[conn.fromNode] ?: -1) ?: continue
                            val toNode = workflow.nodes.getOrNull(nodeIndexMap[conn.toNode] ?: -1) ?: continue
                            val fromSpec = catalogMap[fromNode.typeId]
                            val toSpec = catalogMap[toNode.typeId]
                            val outIdx = fromSpec?.outputs?.indexOfFirst { it.id == conn.fromPort }?.coerceAtLeast(0) ?: 0
                            val inIdx = toSpec?.inputs?.indexOfFirst { it.id == conn.toPort }?.coerceAtLeast(0) ?: 0
                            val p0 = worldToScreen(portWorldOffset(fromNode, nodeIndexMap[fromNode.id]!!, true, outIdx))
                            val p1 = worldToScreen(portWorldOffset(toNode, nodeIndexMap[toNode.id]!!, false, inIdx))
                            val mid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                            if (hypot((tap.x - mid.x).toDouble(), (tap.y - mid.y).toDouble()) < 44.0) {
                                hitConn = conn.id
                                break
                            }
                        }
                        selectedConnectionId = hitConn
                    },
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    zoom = (zoom * gestureZoom).coerceIn(0.45f, 2.0f)
                    panOffset += pan
                }
            },
    ) {
        // Dotted grid + Bezier wires layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            val spacing = 24.dp.toPx() * zoom
            if (spacing >= 10f) {
                val startX = ((panOffset.x % spacing) + spacing) % spacing
                val startY = ((panOffset.y % spacing) + spacing) % spacing
                var x = startX
                while (x < size.width) {
                    var y = startY
                    while (y < size.height) {
                        drawCircle(
                            color = MFlowColors.GridDot,
                            radius = (1.4f * zoom).coerceIn(1f, 2.5f),
                            center = Offset(x, y),
                        )
                        y += spacing
                    }
                    x += spacing
                }
            }

            val nodeMap = workflow.nodes.associateBy { it.id }
            val indexMap = workflow.nodes.withIndex().associate { it.value.id to it.index }

            for (conn in workflow.connections) {
                val fromNode = nodeMap[conn.fromNode] ?: continue
                val toNode = nodeMap[conn.toNode] ?: continue
                val fromIdx = indexMap[fromNode.id] ?: continue
                val toIdx = indexMap[toNode.id] ?: continue
                val fromSpec = catalogMap[fromNode.typeId]
                val toSpec = catalogMap[toNode.typeId]
                val outIdx = fromSpec?.outputs?.indexOfFirst { it.id == conn.fromPort }?.coerceAtLeast(0) ?: 0
                val inIdx = toSpec?.inputs?.indexOfFirst { it.id == conn.toPort }?.coerceAtLeast(0) ?: 0

                val p0 = worldToScreen(portWorldOffset(fromNode, fromIdx, true, outIdx))
                val p1 = worldToScreen(portWorldOffset(toNode, toIdx, false, inIdx))
                val dx = abs(p1.x - p0.x).coerceAtLeast(56f * zoom)

                val path = Path().apply {
                    moveTo(p0.x, p0.y)
                    cubicTo(
                        p0.x + dx * 0.5f,
                        p0.y,
                        p1.x - dx * 0.5f,
                        p1.y,
                        p1.x,
                        p1.y,
                    )
                }
                val isSelected = selectedConnectionId == conn.id
                drawPath(
                    path = path,
                    color = if (isSelected) MFlowColors.Error else MFlowColors.WireIceBlue.copy(alpha = 0.85f),
                    style = Stroke(
                        width = (if (isSelected) 4f else 2.6f) * zoom.coerceAtLeast(0.75f),
                        cap = StrokeCap.Round,
                    ),
                )
            }
        }

        // Interactive node cards
        workflow.nodes.forEachIndexed { idx, node ->
            val spec = catalogMap[node.typeId]
            val worldOrigin = nodeWorldPos(node.id, idx)
            val screenOrigin = worldToScreen(worldOrigin)
            val runState = nodeStates[node.id] ?: NodeRunState.IDLE
            val isSelected = selectedNodeId == node.id

            val inputs = spec?.inputs.orEmpty()
            val outputs = spec?.outputs.orEmpty()
            val maxPorts = maxOf(inputs.size, outputs.size, 1)
            val accent = MFlowColors.categoryAccent(spec?.category ?: NodeCategory.DATA)

            val borderColor = when (runState) {
                NodeRunState.RUNNING -> MFlowColors.SoftBlue
                NodeRunState.SUCCESS -> MFlowColors.Success
                NodeRunState.FAILED -> MFlowColors.Error
                else -> if (isSelected) MFlowColors.SoftBlue else MFlowColors.NodeBorder
            }

            var liveDragOffset by remember(node.id, worldOrigin) { mutableStateOf(Offset.Zero) }

            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (screenOrigin.x + liveDragOffset.x).roundToInt(),
                            (screenOrigin.y + liveDragOffset.y).roundToInt(),
                        )
                    }
                    .width((CARD_WIDTH_DP * zoom).dp)
                    .clip(RoundedCornerShape((12 * zoom).dp))
                    .background(MFlowColors.NodeCard)
                    .border(
                        width = if (isSelected || runState == NodeRunState.RUNNING) 2.dp else 1.dp,
                        color = borderColor,
                        shape = RoundedCornerShape((12 * zoom).dp),
                    )
                    .pointerInput(node.id, zoom, snapToGrid, worldOrigin) {
                        detectDragGestures(
                            onDragStart = {
                                onSelectNode(node.id)
                                liveDragOffset = Offset.Zero
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                liveDragOffset += dragAmount
                            },
                            onDragEnd = {
                                val deltaDp = liveDragOffset / (zoom * density.density)
                                val baseDpX = workflow.layout.positions[node.id]?.x ?: (40.0 + (idx % 3) * 230.0)
                                val baseDpY = workflow.layout.positions[node.id]?.y ?: (60.0 + (idx / 3) * 140.0)
                                var nx = baseDpX + deltaDp.x.toDouble()
                                var ny = baseDpY + deltaDp.y.toDouble()
                                if (snapToGrid) {
                                    val gridDp = 20.0
                                    nx = (nx / gridDp).roundToInt() * gridDp
                                    ny = (ny / gridDp).roundToInt() * gridDp
                                }
                                liveDragOffset = Offset.Zero
                                onMoveNode(node.id, NodePosition(nx, ny))
                            },
                            onDragCancel = {
                                liveDragOffset = Offset.Zero
                            },
                        )
                    }
                    .clickable {
                        selectedConnectionId = null
                        onSelectNode(node.id)
                    },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Header stripe
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((CARD_HEADER_DP * zoom).dp)
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = (10 * zoom).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size((8 * zoom).dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Spacer(Modifier.width((6 * zoom).dp))
                        Text(
                            text = node.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = (12.5f * zoom).sp,
                            ),
                            color = MFlowColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Ports body
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = (6 * zoom).dp),
                    ) {
                        for (rowIdx in 0 until maxPorts) {
                            val inPort = inputs.getOrNull(rowIdx)
                            val outPort = outputs.getOrNull(rowIdx)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((PORT_ROW_HEIGHT_DP * zoom).dp)
                                    .padding(horizontal = (6 * zoom).dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                if (inPort != null) {
                                    val canAccept = pendingOutputPort != null && pendingOutputPort?.nodeId != node.id
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                val src = pendingOutputPort
                                                if (src != null && src.nodeId != node.id) {
                                                    onConnectPorts(src.nodeId, src.portId, node.id, inPort.id)
                                                    pendingOutputPort = null
                                                }
                                            }
                                            .padding(horizontal = 3.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size((11 * zoom).dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (canAccept) MFlowColors.WireIceBlue else MFlowColors.NodeBorder,
                                                )
                                                .border(
                                                    width = 1.5.dp,
                                                    color = if (canAccept) MFlowColors.SoftBlue else MFlowColors.WireIceBlue,
                                                    shape = CircleShape,
                                                ),
                                        )
                                        Spacer(Modifier.width((4 * zoom).dp))
                                        Text(
                                            text = inPort.label,
                                            fontSize = (10f * zoom).sp,
                                            color = MFlowColors.TextMuted,
                                            maxLines = 1,
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(1.dp))
                                }

                                if (outPort != null) {
                                    val isWiringThis = pendingOutputPort?.nodeId == node.id &&
                                        pendingOutputPort?.portId == outPort.id
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                pendingOutputPort = if (isWiringThis) {
                                                    null
                                                } else {
                                                    ActivePortDrag(node.id, outPort.id)
                                                }
                                            }
                                            .padding(horizontal = 3.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = outPort.label,
                                            fontSize = (10f * zoom).sp,
                                            color = if (isWiringThis) MFlowColors.WireIceBlue else MFlowColors.TextMuted,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.width((4 * zoom).dp))
                                        Box(
                                            modifier = Modifier
                                                .size((11 * zoom).dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isWiringThis) MFlowColors.SoftBlue else MFlowColors.WireIceBlue,
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Wiring / delete wire status pill at top of canvas
        if (pendingOutputPort != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
                color = MFlowColors.SurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MFlowColors.SoftBlue),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Tap a target input port to connect",
                        style = MaterialTheme.typography.labelMedium,
                        color = MFlowColors.WireIceBlue,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel wiring",
                        tint = MFlowColors.TextMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { pendingOutputPort = null },
                    )
                }
            }
        } else if (selectedConnectionId != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .clickable {
                        selectedConnectionId?.let(onDeleteConnection)
                        selectedConnectionId = null
                    },
                color = MFlowColors.Error.copy(alpha = 0.2f),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MFlowColors.Error),
            ) {
                Text(
                    text = "Tap here to delete selected wire",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MFlowColors.TextPrimary,
                )
            }
        }

        // Compact bottom-right zoom & reset controls
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp),
            color = MFlowColors.SurfaceElevated.copy(alpha = 0.92f),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MFlowColors.NodeBorder),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { zoom = (zoom - 0.15f).coerceAtLeast(0.45f) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "Zoom out", modifier = Modifier.size(16.dp))
                }
                Text(
                    text = "${(zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MFlowColors.TextPrimary,
                )
                IconButton(
                    onClick = { zoom = (zoom + 0.15f).coerceAtMost(2.0f) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Zoom in", modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = {
                        zoom = 1.0f
                        panOffset = Offset.Zero
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        Icons.Default.CenterFocusStrong,
                        contentDescription = "Reset view",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
