import { Alert, Box, Code, Stack, Table, Text, Title } from "@mantine/core";
import report from "../../../ai-service/simulation-output/simulation.md?raw";
import { parseReport, type Block, type Inline } from "../ai/report";

/** The committed report, parsed once at load (it is part of the build, not fetched). */
const BLOCKS = parseReport(report);

function InlineText({ content }: { content: Inline[] }) {
  return (
    <>
      {content.map((part, index) => {
        switch (part.kind) {
          case "text":
            return <span key={index}>{part.text}</span>;
          case "code":
            return <Code key={index}>{part.text}</Code>;
          case "bold":
            return <b key={index}><InlineText content={part.children} /></b>;
          case "italic":
            return <i key={index}><InlineText content={part.children} /></i>;
        }
      })}
    </>
  );
}

function ReportBlock({ block }: { block: Block }) {
  switch (block.kind) {
    case "heading":
      return <Title order={block.level === 1 ? 2 : block.level === 2 ? 3 : 4} mt="md"><InlineText content={block.content} /></Title>;
    case "paragraph":
      return <Text size="sm"><InlineText content={block.content} /></Text>;
    case "table":
      return (
        <Box style={{ overflowX: "auto" }}>
          <Table striped withTableBorder fz="xs">
            <Table.Thead>
              <Table.Tr>
                {block.header.map((cell, index) => <Table.Th key={index}><InlineText content={cell} /></Table.Th>)}
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {block.rows.map((row, rowIndex) => (
                <Table.Tr key={rowIndex}>
                  {row.map((cell, index) => <Table.Td key={index}><InlineText content={cell} /></Table.Td>)}
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      );
    case "details":
      return (
        <details>
          <summary><Text span size="sm" fw={500}>{block.summary}</Text></summary>
          <Stack gap="xs" mt="xs">
            {block.blocks.map((inner, index) => <ReportBlock key={index} block={inner} />)}
          </Stack>
        </details>
      );
  }
}

/**
 * How we know the AI's learning helps (and where it once hurt): the offline simulation on a synthetic world with known
 * answers, pre-registered before it ran. Shown as committed (ai-service/simulation-output/simulation.md), never edited
 * here. It is evidence about the method, not about accuracy on real IRDAI text.
 */
export function AiEvidencePage() {
  return (
    <Stack maw={1200}>
      <Title order={2}>AI learning evidence</Title>
      <Alert color="orange" title="Synthetic simulation">
        A simulated reviewer on a made-up world with known answers. It shows how the learning behaves (including the
        failure found and fixed between runs 2 and 3, and the conflict rule of run 4); it is not evidence of accuracy
        on real IRDAI text. The plan was written down before the runs, and nothing was tuned after seeing results.
      </Alert>
      {BLOCKS.map((block, index) => <ReportBlock key={index} block={block} />)}
    </Stack>
  );
}
