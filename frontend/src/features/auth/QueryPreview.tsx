import {
  Table,
  TableBody,
  TableCell,
  TableColumn,
  TableHeader,
  TableRow,
} from '@/components/boardui/components/base/table/table'

export default function QueryPreview() {
  return (
    <figure className="hero-example min-w-0 border-y border-border py-4">
      <figcaption className="mb-3 font-semibold">
        Which products sold the most?
      </figcaption>
      <Table aria-label="Sample query results" size="sm" className="hero-table">
        <TableHeader>
          <TableColumn isRowHeader>Product</TableColumn>
          <TableColumn>Units sold</TableColumn>
        </TableHeader>
        <TableBody>
          <TableRow>
            <TableCell>Desk lamp</TableCell>
            <TableCell>182</TableCell>
          </TableRow>
          <TableRow>
            <TableCell>Notebook</TableCell>
            <TableCell>147</TableCell>
          </TableRow>
          <TableRow>
            <TableCell>Monitor stand</TableCell>
            <TableCell>106</TableCell>
          </TableRow>
        </TableBody>
      </Table>
    </figure>
  )
}
